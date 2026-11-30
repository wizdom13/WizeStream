/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import androidx.preference.PreferenceManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.sync.HistorySyncCategory
import org.schabi.newpipe.sync.PairingException
import org.schabi.newpipe.testUtil.TestDatabase

@RunWith(AndroidJUnit4::class)
class HistoryDeferredSyncInitializationTest {
    @get:Rule
    val databaseRule = TestDatabase()

    private val application = ApplicationProvider.getApplicationContext<Context>()
    private val preferences = PreferenceManager.getDefaultSharedPreferences(application)
    private val watchKey = application.getString(R.string.enable_watch_history_key)
    private val database get() = databaseRule.database
    private lateinit var context: SecureStateContext
    private lateinit var profile: String
    private var alternateProfile: String? = null
    private var previousWatch: Boolean? = null
    private var previousIncognito: Boolean? = null

    @Before
    fun setUp() {
        previousWatch = preferences.all[watchKey] as? Boolean
        previousIncognito = preferences.all[IncognitoMode.KEY] as? Boolean
        preferences.edit().putBoolean(watchKey, true).putBoolean(IncognitoMode.KEY, false).commit()
        profile = ProfileManager.getActiveProfileId(application)
        context = SecureStateContext(application, File(application.cacheDir, "history-sync-${UUID.randomUUID()}").apply { mkdirs() })
    }

    @After
    fun tearDown() {
        ProfileManager.setActiveProfile(application, profile)
        alternateProfile?.let { ProfileManager.deleteProfile(application, it) }
        restoreBoolean(watchKey, previousWatch)
        restoreBoolean(IncognitoMode.KEY, previousIncognito)
        context.directory.deleteRecursively()
    }

    @Test
    fun firstWriteInitializesSecureStateOffMainAndKeepsTheCapturedProfile() {
        val manager = createManagerOnMain()
        assertEquals(0, context.accesses.get())
        assertFalse(context.stateFile.exists())
        alternateProfile = requireNotNull(ProfileManager.createProfile(application, "Deferred ${UUID.randomUUID().toString().take(8)}")).id
        val video = video("profile")

        manager.onViewed(video).blockingGet()
        manager.saveStreamState(video, 12_000).blockingAwait()

        assertEquals(1, context.accesses.get())
        assertTrue(context.stateFile.isFile)
        assertEquals(1, database.streamHistoryDAO().getAllDirectForProfile(profile).size)
        assertTrue(database.streamHistoryDAO().getAllDirectForProfile(requireNotNull(alternateProfile)).isEmpty())
        val records = database.historySyncDAO().getRecordsForProfile(HistorySyncCategory.WATCH.name, profile)
        assertEquals(setOf("WATCH_EVENT", "PLAYBACK_PROGRESS"), records.map { it.recordType }.toSet())
        assertTrue(database.historySyncDAO().getRecordsForProfile(HistorySyncCategory.WATCH.name, requireNotNull(alternateProfile)).isEmpty())
    }

    @Test
    fun newRecorderDecryptsExistingIdentityOffMainWithoutReplacingIt() {
        createManagerOnMain().onViewed(video("first")).blockingGet()
        val originalIdentity = database.historySyncDAO().getChangeOrigins(HistorySyncCategory.WATCH.name).single()
        val originalSecureState = context.stateFile.readBytes()
        val manager = createManagerOnMain()
        assertEquals(1, context.accesses.get())

        manager.onViewed(video("second")).blockingGet()

        assertEquals(2, context.accesses.get())
        assertEquals(listOf(originalIdentity), database.historySyncDAO().getChangeOrigins(HistorySyncCategory.WATCH.name))
        assertArrayEquals(originalSecureState, context.stateFile.readBytes())
        assertEquals(2, database.streamHistoryDAO().getAllDirectForProfile(profile).size)
    }

    @Test
    fun deferredRecorderKeepsItsDatabaseAndNewRecorderUsesReplacementIdentity() {
        val originalManager = createManagerOnMain()
        val replacement = Room.inMemoryDatabaseBuilder(application, AppDatabase::class.java).allowMainThreadQueries().build()
        replaceDatabase(replacement)
        try {
            val originalVideo = video("original")
            originalManager.onViewed(originalVideo).blockingGet()
            assertEquals(1, database.streamHistoryDAO().getAllDirectForProfile(profile).size)
            assertTrue(replacement.streamHistoryDAO().getAllDirectForProfile(profile).isEmpty())
            val originalIdentity = database.historySyncDAO().getChangeOrigins(HistorySyncCategory.WATCH.name).single()

            // Simulate new secure state after a restore/reset without clearing the app's real key.
            assertTrue(context.stateFile.delete())
            val replacementManager = createManagerOnMain()
            assertEquals(1, context.accesses.get())
            val replacementVideo = video("replacement")
            replacementManager.onViewed(replacementVideo).blockingGet()

            assertEquals(2, context.accesses.get())
            assertEquals(1, replacement.streamHistoryDAO().getAllDirectForProfile(profile).size)
            assertNull(database.streamDAO().getStreamDirect(0, replacementVideo.url))
            assertNull(replacement.streamDAO().getStreamDirect(0, originalVideo.url))
            val replacementIdentity = replacement.historySyncDAO().getChangeOrigins(HistorySyncCategory.WATCH.name).single()
            assertNotEquals(originalIdentity, replacementIdentity)
        } finally {
            replaceDatabase(database)
            replacement.close()
        }
    }

    @Test
    fun failedDeferredInitializationRollsBackTheWriteAndCanRetry() {
        context.stateFile.writeText("invalid secure synchronization state")
        val manager = createManagerOnMain()
        assertEquals(0, context.accesses.get())
        val video = video("retry")

        manager.onViewed(video).test().awaitDone(10, TimeUnit.SECONDS).assertError(PairingException::class.java)

        assertNull(database.streamDAO().getStreamDirect(0, video.url))
        assertTrue(database.streamHistoryDAO().getAllDirectForProfile(profile).isEmpty())
        assertTrue(database.historySyncDAO().getRecords(HistorySyncCategory.WATCH.name).isEmpty())
        assertTrue(context.stateFile.delete())
        manager.onViewed(video).blockingGet()
        assertEquals(1, database.streamHistoryDAO().getAllDirectForProfile(profile).size)
        assertEquals(1, database.historySyncDAO().getRecordsForProfile(HistorySyncCategory.WATCH.name, profile).size)
    }

    private fun createManagerOnMain(): HistoryRecordManager {
        lateinit var manager: HistoryRecordManager
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            manager = HistoryRecordManager(context)
        }
        return manager
    }

    private fun replaceDatabase(value: AppDatabase) {
        synchronized(NewPipeDatabase::class.java) {
            NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }.set(null, value)
        }
    }

    private fun video(id: String) = StreamInfo(0, id, "https://example.com/$id", id).apply {
        streamType = StreamType.VIDEO_STREAM
        duration = 60
        uploaderName = "Channel"
    }

    private fun restoreBoolean(key: String, value: Boolean?) {
        preferences.edit().apply {
            if (value == null) remove(key) else putBoolean(key, value)
        }.commit()
    }

    private class SecureStateContext(base: Context, val directory: File) : ContextWrapper(base) {
        val accesses = AtomicInteger()
        val stateFile get() = File(directory, "device_sync_state_v1")

        override fun getApplicationContext(): Context = this

        override fun getNoBackupFilesDir(): File {
            check(Looper.myLooper() != Looper.getMainLooper()) { "Secure synchronization state accessed from the UI thread" }
            accesses.incrementAndGet()
            return directory
        }
    }
}
