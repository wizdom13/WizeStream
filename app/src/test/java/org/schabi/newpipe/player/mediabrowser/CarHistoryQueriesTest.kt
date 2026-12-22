/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediabrowser

import android.app.Application
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.database.Cursor
import android.os.CancellationSignal
import android.os.Looper
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.session.LibraryResult
import androidx.preference.PreferenceManager
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import java.time.OffsetDateTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit.SECONDS
import java.util.function.Consumer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.history.model.StreamHistoryEntry
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.profiles.ProfileManager

/** Uses Room's generated queries and mappers, recording the real SQLite result sizes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CarHistoryQueriesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val reads = CopyOnWriteArrayList<HistoryRead>()
    private val browsers = mutableListOf<MediaBrowserImpl>()
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null
    private lateinit var database: AppDatabase
    private val dao get() = database.streamHistoryDAO()

    @Before
    @Suppress("DEPRECATION")
    fun setUp() {
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        shadowOf(context.packageManager).installPackage(
            PackageInfo().apply {
                packageName = "android"
                signatures = arrayOf(Signature("00"))
            }
        )
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .openHelperFactory(HistoryReadFactory(reads))
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
    }

    @After
    fun tearDown() {
        browsers.forEach(MediaBrowserImpl::dispose)
        databaseField.set(null, previousDatabase)
        database.close()
        RxJavaPlugins.reset()
    }

    @Test
    fun joinedHistoryReadsKeepVisitsWithoutReturningProfileIds() {
        val seed = seedHistory()
        reads.clear()
        assertEquals(seed.entries, dao.getHistoryForProfile(PROFILE).blockingFirst())
        assertEquals(seed.entries.size + 2, dao.getHistory().blockingFirst().size)
        assertEquals(seed.entries.size, dao.getHistorySortedByIdForProfile(PROFILE).blockingFirst().size)
        assertEquals(seed.entries.size + 2, dao.getHistorySortedById().blockingFirst().size)
        assertEquals(seed.entries.take(2), dao.getRecentHistoryForProfile(PROFILE, 2).blockingGet())
        val latest = seed.entries.first()
        assertEquals(latest, dao.getHistoryItemForProfile(PROFILE, latest.streamId).blockingGet())
        assertEquals(6, reads.count { it.hasStreamMetadata })
        assertTrue(reads.none { it.hasProfileId })
    }

    @Test
    fun historyObservationRemainsScalarAndEmitsForUnchangedPresence() {
        val stream = stream("Observed")
        val observer = dao.observeHistoryChangesForProfile(PROFILE).test()
        try {
            observer.awaitCount(1).assertValues(false)
            dao.insert(StreamHistoryEntity(stream.uid, WATCHED_AT, 1, PROFILE))
            observer.awaitCount(2).assertValues(false, true)

            // Metadata-only writes must refresh car items even though history is still present.
            database.streamDAO().update(stream.copy(title = "Updated title"))
            observer.awaitCount(3).assertValues(false, true, true)
            dao.insert(StreamHistoryEntity(stream.uid, WATCHED_AT.plusMinutes(1), 2, PROFILE))
            observer.awaitCount(4).assertValues(false, true, true, true)
            dao.deleteAllForProfile(PROFILE)
            observer.awaitCount(5).assertValues(false, true, true, true, false).assertNoErrors()

            assertEquals(5, reads.size)
            assertTrue(reads.all { it.rowCount == 1 && it.columnCount == 1 && !it.hasStreamMetadata })
        } finally {
            observer.cancel()
        }
    }

    @Test
    fun recentHistoryBoundsSQLiteRowsAndPreservesVisitsAndProfileIsolation() {
        val seed = seedHistory()
        for (limit in listOf(100, 20, 1, 0)) {
            reads.clear()
            assertEquals(seed.entries.take(limit), dao.getRecentHistoryForProfile(PROFILE, limit).blockingGet())
            assertEquals(listOf(limit), hydratedRowCounts())
        }
    }

    @Test
    fun historyItemLookupReturnsOnlyTheLatestVisitInTheRequestedProfile() {
        val seed = seedHistory()
        val latest = seed.entries.first()
        reads.clear()
        assertEquals(latest, dao.getHistoryItemForProfile(PROFILE, latest.streamId).blockingGet())
        assertEquals(seed.foreignEntry, dao.getHistoryItemForProfile(OTHER_PROFILE, latest.streamId).blockingGet())
        dao.getHistoryItemForProfile(PROFILE, seed.foreignOnlyStream.uid).test().assertResult()
        dao.getHistoryItemForProfile("missing-profile", latest.streamId).test().assertResult()
        dao.getHistoryItemForProfile(PROFILE, -1).test().assertResult()
        assertEquals(listOf(1, 1, 0, 0, 0), hydratedRowCounts())
    }

    @Test
    fun browserObservesWithoutHydrationAndLoadsOnlyEachCarCollectionsLimit() {
        val seed = seedHistory()
        reads.clear()
        val browser = browser()
        assertTrue("Browser construction must register a scalar history observer", reads.isNotEmpty())
        assertTrue("Playback alone must not hydrate history for the car", reads.none { it.hasStreamMetadata })

        for ((parent, limit) in listOf(ID_HISTORY to 100, ID_CONTINUE to 20, ID_RECENT to 1)) {
            reads.clear()
            val items = children(browser, parent)
            assertEquals(seed.entries.take(limit).map { it.streamId }, items.map { it.mediaId.toUri().lastPathSegment!!.toLong() })
            assertEquals(seed.entries.take(limit).map { it.streamEntity.title }, items.map { it.mediaMetadata.title.toString() })
            assertEquals("The database must return only the requested rows for $parent", listOf(limit), hydratedRowCounts())
        }
    }

    @Test
    fun browserRebindsTheActiveProfileAndDisposesItsObservers() {
        val firstProfile = ProfileManager.getActiveProfileId(context)
        val secondProfile = ProfileManager.createProfile(context, "Other listener")!!.id
        val first = stream("First listener")
        val second = stream("Second listener")
        dao.insert(StreamHistoryEntity(first.uid, WATCHED_AT, 1, firstProfile))
        dao.insert(StreamHistoryEntity(second.uid, WATCHED_AT.plusMinutes(1), 1, secondProfile))
        assertTrue(ProfileManager.setActiveProfile(context, firstProfile))
        val notifications = mutableListOf<String>()
        val browser = browser(notifications::add)
        assertEquals(listOf(first.title), children(browser, ID_HISTORY).map { it.mediaMetadata.title.toString() })

        assertTrue(ProfileManager.setActiveProfile(context, secondProfile))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(second.title), children(browser, ID_HISTORY).map { it.mediaMetadata.title.toString() })
        notifications.clear()
        dao.insert(StreamHistoryEntity(second.uid, WATCHED_AT.plusMinutes(2), 2, secondProfile))
        assertEquals("The previous profile observer must be removed", HISTORY_PARENTS, notifications.filter { it in HISTORY_PARENTS })

        browser.dispose()
        notifications.clear()
        reads.clear()
        dao.insert(StreamHistoryEntity(second.uid, WATCHED_AT.plusMinutes(3), 3, secondProfile))
        assertTrue(ProfileManager.setActiveProfile(context, firstProfile))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(notifications.isEmpty())
        assertTrue("Disposal must also remove the history invalidation subscription", reads.isEmpty())
    }

    private fun browser(onChanged: (String) -> Unit = {}): MediaBrowserImpl = MediaBrowserImpl(context, Consumer(onChanged)).also(browsers::add)

    private fun children(browser: MediaBrowserImpl, parent: String): List<MediaItem> {
        val result = browser.onGetChildren(parent, 0, 200, null).get(5, SECONDS)
        assertEquals(LibraryResult.RESULT_SUCCESS, result.resultCode)
        return requireNotNull(result.value)
    }

    private fun hydratedRowCounts(): List<Int> = reads.filter { it.hasStreamMetadata }.map { it.rowCount }

    private fun stream(title: String): StreamEntity = StreamEntity(
        serviceId = 0,
        url = "https://example.com/$title",
        title = title,
        streamType = StreamType.AUDIO_STREAM,
        duration = 300,
        uploader = "Saved uploader"
    ).also { database.streamDAO().upsert(it) }

    private fun seedHistory(): Seed = database.runInTransaction<Seed> {
        val streams = listOf(stream("First"), stream("Second"))
        val entries = (0 until 130).map { index ->
            val stream = streams[index % streams.size]
            val visit = StreamHistoryEntity(stream.uid, WATCHED_AT.plusMinutes(index.toLong()), index + 1L, PROFILE)
            dao.insert(visit)
            StreamHistoryEntry(stream, stream.uid, visit.accessDate, visit.repeatCount)
        }.asReversed()
        val foreign = StreamHistoryEntity(streams.last().uid, WATCHED_AT.plusDays(1), 999, OTHER_PROFILE)
        dao.insert(foreign)
        val foreignOnly = stream("Only another profile")
        dao.insert(StreamHistoryEntity(foreignOnly.uid, WATCHED_AT.plusDays(2), 1, OTHER_PROFILE))
        Seed(entries, StreamHistoryEntry(streams.last(), foreign.streamUid, foreign.accessDate, foreign.repeatCount), foreignOnly)
    }

    private data class Seed(val entries: List<StreamHistoryEntry>, val foreignEntry: StreamHistoryEntry, val foreignOnlyStream: StreamEntity)

    private data class HistoryRead(val rowCount: Int, val columnCount: Int, val hasStreamMetadata: Boolean, val hasProfileId: Boolean)

    /** Observes real cursors without changing their rows, ordering or mapping. */
    private class HistoryReadFactory(private val reads: MutableList<HistoryRead>) : SupportSQLiteOpenHelper.Factory {
        override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
            val delegate = FrameworkSQLiteOpenHelperFactory().create(configuration)
            return object : SupportSQLiteOpenHelper by delegate {
                override val writableDatabase: SupportSQLiteDatabase get() = wrap(delegate.writableDatabase)
                override val readableDatabase: SupportSQLiteDatabase get() = wrap(delegate.readableDatabase)
            }
        }

        private fun wrap(delegate: SupportSQLiteDatabase): SupportSQLiteDatabase = object : SupportSQLiteDatabase by delegate {
            override fun query(query: SupportSQLiteQuery): Cursor = record(query.sql, delegate.query(query))

            override fun query(query: SupportSQLiteQuery, cancellationSignal: CancellationSignal?): Cursor = record(query.sql, delegate.query(query, cancellationSignal))

            private fun record(sql: String, cursor: Cursor): Cursor {
                if (sql.contains("stream_history") && sql.contains("streams")) {
                    reads.add(HistoryRead(cursor.count, cursor.columnCount, "uid" in cursor.columnNames, "profile_id" in cursor.columnNames))
                }
                return cursor
            }
        }
    }

    companion object {
        private const val PROFILE = ProfileManager.DEFAULT_PROFILE_ID
        private const val OTHER_PROFILE = "other-profile"
        private val WATCHED_AT = OffsetDateTime.parse("2026-12-01T10:00:00Z")
        private val HISTORY_PARENTS = listOf(ID_CONTINUE, ID_RECENT, ID_HISTORY)
    }
}
