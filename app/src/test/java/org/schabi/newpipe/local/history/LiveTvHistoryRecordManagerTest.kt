/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.history

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import androidx.room.Room
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.sync.HistorySyncCategory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LiveTvHistoryRecordManagerTest {
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null
    private lateinit var database: AppDatabase
    private lateinit var context: LocalHistoryContext
    private lateinit var preferences: SharedPreferences
    private lateinit var profile: String
    private lateinit var watchHistoryKey: String

    @Before
    fun setUp() {
        val application = RuntimeEnvironment.getApplication()
        context = LocalHistoryContext(application)
        preferences = PreferenceManager.getDefaultSharedPreferences(context)
        preferences.edit().clear().commit()
        watchHistoryKey = context.getString(R.string.enable_watch_history_key)
        preferences.edit().putBoolean(watchHistoryKey, true).commit()
        profile = ProfileManager.getActiveProfileId(context)
        database = Room.inMemoryDatabaseBuilder(application, AppDatabase::class.java)
            .allowMainThreadQueries().build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
    }

    @After
    fun tearDown() {
        databaseField.set(null, previousDatabase)
        if (::database.isInitialized) database.close()
        if (::preferences.isInitialized) preferences.edit().clear().commit()
    }

    @Test
    fun channelVisitsPersistMetadataAndUpdateOneHistoryEntryWithoutSyncInitialization() {
        val manager = HistoryRecordManager(context)
        val first = channel()
        assertNotNull(manager.onViewed(first).blockingGet())
        val originalHistory = database.streamHistoryDAO().getAllDirectForProfile(profile).single()
        assertEquals(1L, originalHistory.repeatCount)

        val updated = channel(title = "Updated channel", group = "World news", logo = "https://images.example/updated.png")
        assertNotNull(manager.onViewed(updated).blockingGet())

        val history = database.streamHistoryDAO().getAllDirectForProfile(profile).single()
        assertEquals(originalHistory.streamUid, history.streamUid)
        assertEquals(2L, history.repeatCount)
        assertFalse(history.accessDate.isBefore(originalHistory.accessDate))
        val saved = checkNotNull(database.streamDAO().getStreamDirect(history.streamUid))
        assertEquals(PlayQueueItem.LIVE_TV_SERVICE_ID, saved.serviceId)
        assertEquals("LIVE_TV", saved.sourceType)
        assertEquals(updated.url, saved.url)
        assertEquals(updated.title, saved.title)
        assertEquals(updated.uploader, saved.uploader)
        assertEquals(updated.mimeType, saved.mimeType)
        assertEquals(updated.localThumbnailUrl, saved.thumbnailUrl)
        assertTrue(saved.toPlayQueueItem().isLiveTv)
        assertEquals(2L, manager.streamStatistics.blockingFirst().single().watchCount)
        assertTrue(database.streamStateDAO().getAllDirect().isEmpty())
        assertTrue(database.historySyncDAO().getRecords(HistorySyncCategory.WATCH.name).isEmpty())
        assertEquals(0, context.secureStateAccesses.get())
    }

    @Test
    fun aQueuedVisitKeepsItsCapturedProfileWhenTheActiveProfileChanges() {
        val originalManager = HistoryRecordManager(context)
        val pending = originalManager.onViewed(channel())
        val alternate = checkNotNull(ProfileManager.createProfile(context, "Other viewer")).id
        assertEquals(alternate, ProfileManager.getActiveProfileId(context))

        assertNotNull(pending.blockingGet())
        assertEquals(1L, database.streamHistoryDAO().getAllDirectForProfile(profile).single().repeatCount)
        assertTrue(database.streamHistoryDAO().getAllDirectForProfile(alternate).isEmpty())

        val alternateManager = HistoryRecordManager(context)
        alternateManager.onViewed(channel()).blockingGet()
        alternateManager.onViewed(channel()).blockingGet()
        assertEquals(1L, database.streamHistoryDAO().getAllDirectForProfile(profile).single().repeatCount)
        assertEquals(2L, database.streamHistoryDAO().getAllDirectForProfile(alternate).single().repeatCount)
        assertEquals(1L, originalManager.streamStatistics.blockingFirst().single().watchCount)
        assertEquals(2L, alternateManager.streamStatistics.blockingFirst().single().watchCount)
        assertEquals(0, context.secureStateAccesses.get())
    }

    @Test
    fun disablingHistoryBeforeTheCallOrBeforeExecutionPreventsTheVisit() {
        val manager = HistoryRecordManager(context)
        preferences.edit().putBoolean(watchHistoryKey, false).commit()
        assertNull(manager.onViewed(channel()).blockingGet())

        preferences.edit().putBoolean(watchHistoryKey, true).commit()
        val pending = manager.onViewed(channel())
        preferences.edit().putBoolean(watchHistoryKey, false).commit()
        assertNull(pending.blockingGet())

        assertNoTvRecord()
        preferences.edit().putBoolean(watchHistoryKey, true).commit()
        assertNotNull(manager.onViewed(channel()).blockingGet())
        assertEquals(1L, database.streamHistoryDAO().getAllDirectForProfile(profile).single().repeatCount)
    }

    @Test
    fun incognitoBeforeTheCallOrBeforeExecutionPreventsTheVisit() {
        val manager = HistoryRecordManager(context)
        IncognitoMode.setEnabled(context, true)
        assertNull(manager.onViewed(channel()).blockingGet())

        IncognitoMode.setEnabled(context, false)
        val pending = manager.onViewed(channel())
        IncognitoMode.setEnabled(context, true)
        assertNull(pending.blockingGet())

        assertNoTvRecord()
        IncognitoMode.setEnabled(context, false)
        assertNotNull(manager.onViewed(channel()).blockingGet())
        assertEquals(1L, database.streamHistoryDAO().getAllDirectForProfile(profile).single().repeatCount)
    }

    @Test
    fun aQueuedVisitCannotRecreateHistoryForADeletedProfile() {
        val removed = checkNotNull(ProfileManager.createProfile(context, "Removed viewer")).id
        val manager = HistoryRecordManager(context)
        val pending = manager.onViewed(channel())

        // Profile deletion also clears private archives. Guard only the queued TV writer's access.
        assertTrue(ProfileManager.deleteProfile(context.baseContext, removed))
        assertTrue(ProfileManager.isProfileSyncTombstoned(context, removed))
        assertNull(pending.blockingGet())
        assertTrue(database.streamHistoryDAO().getAllDirectForProfile(removed).isEmpty())
        assertNoTvRecord()
    }

    @Test
    fun deletingAChannelVisitIsProfileScopedAndDoesNotInitializeSync() {
        val originalManager = HistoryRecordManager(context)
        originalManager.onViewed(channel()).blockingGet()
        val alternate = checkNotNull(ProfileManager.createProfile(context, "Other viewer")).id
        val alternateManager = HistoryRecordManager(context)
        alternateManager.onViewed(channel()).blockingGet()
        val stream = checkNotNull(database.streamDAO().getStreamDirect(PlayQueueItem.LIVE_TV_SERVICE_ID, channel().url))

        originalManager.deleteStreamHistoryAndState(stream.uid).blockingAwait()

        assertTrue(database.streamHistoryDAO().getAllDirectForProfile(profile).isEmpty())
        assertEquals(1L, database.streamHistoryDAO().getAllDirectForProfile(alternate).single().repeatCount)
        assertEquals(1, alternateManager.streamStatistics.blockingFirst().size)
        assertTrue(database.historySyncDAO().getRecords(HistorySyncCategory.WATCH.name).isEmpty())
        assertEquals(0, context.secureStateAccesses.get())
    }

    @Test
    fun tvVisitsNeverSaveOrRestoreVodPositionsAndLocalResumeStillWorks() {
        val manager = HistoryRecordManager(context)
        val television = channel()
        manager.onViewed(television).blockingGet()
        manager.saveStreamState(television, 60_000).blockingAwait()
        assertTrue(database.streamStateDAO().getAllDirect().isEmpty())

        val stream = checkNotNull(database.streamDAO().getStreamDirect(PlayQueueItem.LIVE_TV_SERVICE_ID, television.url))
        database.streamStateDAO().upsert(StreamStateEntity(stream.uid, 90_000, profile))
        assertNull(manager.loadStreamState(television).blockingGet())
        manager.saveStreamState(television, 120_000).blockingAwait()
        assertEquals(90_000L, database.streamStateDAO().getStateDirectForProfile(profile, stream.uid)?.progressMillis)

        val local = PlayQueueItem.localMedia(
            "Local video", "content://media/external/video/media/42", 120, "Artist", null, "Movies", "video/mp4", 42, true, null
        )
        manager.onViewed(local).blockingGet()
        manager.saveStreamState(local, 30_000).blockingAwait()
        assertEquals(30_000L, manager.loadStreamState(local).blockingGet()?.progressMillis)
        assertEquals(0, context.secureStateAccesses.get())
    }

    private fun assertNoTvRecord() {
        assertNull(database.streamDAO().getStreamDirect(PlayQueueItem.LIVE_TV_SERVICE_ID, channel().url))
        assertTrue(database.streamHistoryDAO().getAllDirect().isEmpty())
        assertTrue(database.streamStateDAO().getAllDirect().isEmpty())
        assertEquals(0, context.secureStateAccesses.get())
    }

    private fun channel(
        title: String = "News channel",
        group: String = "News",
        logo: String = "https://images.example/news.png"
    ): PlayQueueItem = PlayQueueItem.liveTv(title, "https://tv.example/live.m3u8", group, "application/x-mpegURL", logo)

    private class LocalHistoryContext(base: Context) : ContextWrapper(base) {
        val secureStateAccesses = AtomicInteger()

        override fun getApplicationContext(): Context = this

        override fun getNoBackupFilesDir(): File {
            secureStateAccesses.incrementAndGet()
            error("Local TV history must not initialize secure synchronization state")
        }
    }
}
