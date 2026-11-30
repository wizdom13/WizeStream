/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import androidx.room.Room
import java.io.File
import java.time.OffsetDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.history.model.SearchHistoryEntry
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.LocalItemListAdapter
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HistoryReadOnlyInitializationTest {
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
    }

    @After
    fun tearDown() {
        databaseField.set(null, previousDatabase)
        database.close()
    }

    @Test
    fun historyAndAdapterConstructionAndQueriesDoNotAccessSecureSyncState() {
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getApplicationContext(): Context = this

            override fun getNoBackupFilesDir(): File = error("Read-only history must not access secure synchronization state")
        }
        val profile = ProfileManager.getActiveProfileId(context)
        val watchedAt = OffsetDateTime.parse("2026-11-30T10:00:00Z")
        val streamId = database.streamDAO().upsert(
            StreamEntity(serviceId = 0, url = "https://example.com/history", title = "Saved video", streamType = StreamType.VIDEO_STREAM, duration = 60, uploader = "Channel")
        )
        database.streamHistoryDAO().insert(StreamHistoryEntity(streamId, watchedAt, 1, profile))
        database.searchHistoryDAO().insert(SearchHistoryEntry(watchedAt, 0, "saved query", profileId = profile))

        assertSame(Looper.getMainLooper(), Looper.myLooper())
        val manager = HistoryRecordManager(context)
        val adapter = LocalItemListAdapter(context)
        val snapshots = manager.getStreamStatisticsForDisplay(true).take(2).toList().blockingGet()
        assertEquals(listOf(false, true), snapshots.map { it.isComplete })
        assertEquals(listOf(streamId), snapshots.last().entries.map { it.streamId })
        assertEquals(listOf("saved query"), manager.getRelatedSearches("", 10, 10).blockingFirst())
        adapter.addItems(snapshots.last().entries)
        assertEquals(1, adapter.itemsList.size)
    }
}
