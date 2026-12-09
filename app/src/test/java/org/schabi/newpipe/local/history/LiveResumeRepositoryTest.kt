/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.app.Application
import androidx.preference.PreferenceManager
import androidx.room.Room
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.MockedConstruction
import org.mockito.Mockito.framework
import org.mockito.Mockito.mockConstruction
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.LiveResumePosition
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.sync.HistorySyncRecorder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LiveResumeRepositoryTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null
    private lateinit var database: AppDatabase
    private lateinit var repository: LiveResumeRepository
    private lateinit var profile: String
    private lateinit var sync: MockedConstruction<HistorySyncRecorder>
    private val info = StreamInfo(0, "live", "https://example.org/live", "Live").apply {
        streamType = StreamType.LIVE_STREAM
        duration = -1
    }
    private val item = PlayQueueItem(info)
    private val point = LiveResumePosition(1_800_000_000_000, 1_800_000_530_000, 1_800_000_600_000)

    @Before fun setup() {
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        RxJavaPlugins.setSingleSchedulerHandler { Schedulers.trampoline() }
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        profile = ProfileManager.getActiveProfileId(context)
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
        sync = mockConstruction(HistorySyncRecorder::class.java)
        repository = LiveResumeRepository(context) { database }
    }

    @After fun cleanup() {
        sync.close()
        databaseField.set(null, previousDatabase)
        database.close()
        RxJavaPlugins.reset()
        framework().clearInlineMocks()
    }

    @Test fun checkpointPersistenceDoesNotCreateOrdinaryProgressOrSyncRecords() {
        repository.record(profile, item, point).blockingAwait()
        val saved = requireNotNull(repository.load(profile, item).blockingGet())
        assertEquals(point.presentationStartMs, saved.presentationStartMs)
        assertEquals(point.positionTimeMs, saved.positionTimeMs)
        assertEquals(profile, saved.profileId)
        assertTrue(database.streamStateDAO().getAllDirect().isEmpty())
        assertTrue(sync.constructed().isEmpty())
    }

    @Test fun liveHistoryNeverUsesLegacyRelativeOffsetsEvenWithPositiveProviderDuration() {
        info.duration = 600
        val liveItem = PlayQueueItem(info)
        val id = database.streamDAO().upsert(StreamEntity(liveItem))
        database.streamStateDAO().upsert(StreamStateEntity(id, 30_000, profile))
        val history = HistoryRecordManager(context)
        assertNull(history.loadStreamState(liveItem).blockingGet())
        assertNull(history.loadStreamState(info).blockingGet())
        history.saveStreamState(info, 45_000).blockingAwait()
        assertEquals(30_000L, database.streamStateDAO().getStateDirectForProfile(profile, id)!!.progressMillis)
        repository.record(profile, liveItem, point).blockingAwait()
        assertNull(database.streamStateDAO().getStateDirectForProfile(profile, id))
    }

    @Test fun theSameSourceHasIndependentCheckpointsForEachProfile() {
        repository.record(profile, item, point).blockingAwait()
        val other = requireNotNull(ProfileManager.createProfile(context, "Other viewer")).id
        assertNull(repository.load(other, item).blockingGet())
        repository.record(other, item, point.copy(positionTimeMs = point.positionTimeMs + 10_000)).blockingAwait()
        assertEquals(point.positionTimeMs + 10_000, repository.load(other, item).blockingGet()!!.positionTimeMs)
        assertNull(repository.load(profile, item).blockingGet())
        assertTrue(ProfileManager.setActiveProfile(context, profile))
        assertEquals(point.positionTimeMs, repository.load(profile, item).blockingGet()!!.positionTimeMs)
    }

    @Test fun queuedWritesCannotMigrateToANewActiveProfile() {
        val queued = repository.record(profile, item, point)
        requireNotNull(ProfileManager.createProfile(context, "Other viewer"))
        queued.blockingAwait()
        assertNull(database.streamDAO().getStreamDirect(item.serviceId, item.url))
    }

    @Test fun incognitoBlocksReadsAndBothImmediateAndQueuedWrites() {
        repository.record(profile, item, point).blockingAwait()
        val queued = repository.record(profile, item, point.copy(positionTimeMs = point.positionTimeMs + 10_000))
        IncognitoMode.setEnabled(context, true)
        queued.blockingAwait()
        repository.record(profile, item, point.copy(positionTimeMs = point.positionTimeMs + 20_000)).blockingAwait()
        assertNull(repository.load(profile, item).blockingGet())
        IncognitoMode.setEnabled(context, false)
        assertEquals(point.positionTimeMs, repository.load(profile, item).blockingGet()!!.positionTimeMs)
    }

    @Test fun briefPrivateSessionRetiresPreviouslyQueuedCheckpointAndLookup() {
        repository.record(profile, item, point).blockingAwait()
        val queued = repository.record(profile, item, point.copy(positionTimeMs = point.positionTimeMs + 10_000))
        val lookup = repository.load(profile, item)
        IncognitoMode.setEnabled(context, true)
        val privateLookup = repository.load(profile, item)
        IncognitoMode.setEnabled(context, false)
        queued.blockingAwait()
        assertNull(lookup.blockingGet())
        assertNull(privateLookup.blockingGet())
        assertEquals(point.positionTimeMs, repository.load(profile, item).blockingGet()!!.positionTimeMs)
    }

    @Test fun disabledHistoryBlocksAQueuedCheckpointAtExecution() {
        val queued = repository.record(profile, item, point)
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(context.getString(R.string.enable_watch_history_key), false).commit()
        queued.blockingAwait()
        assertNull(database.streamDAO().getStreamDirect(item.serviceId, item.url))
    }

    @Test fun clearingProgressRemovesLiveCheckpointsAndInvalidatesQueuedWrites() {
        repository.record(profile, item, point).blockingAwait()
        val queued = repository.record(profile, item, point.copy(positionTimeMs = point.positionTimeMs + 10_000))
        HistoryRecordManager(context).deleteCompleteStreamStateHistory().blockingGet()
        queued.blockingAwait()
        assertNull(repository.load(profile, item).blockingGet())
    }

    @Test fun deletingOneHistoryEntryClearsOnlyItsProfileCheckpoint() {
        repository.record(profile, item, point).blockingAwait()
        val id = requireNotNull(repository.load(profile, item).blockingGet()).streamId
        val other = requireNotNull(ProfileManager.createProfile(context, "Other viewer")).id
        repository.record(other, item, point).blockingAwait()
        assertTrue(ProfileManager.setActiveProfile(context, profile))
        HistoryRecordManager(context).deleteStreamHistoryAndState(id).blockingAwait()
        assertNull(database.liveResumeDAO().get(profile, id))
        assertNotNull(database.liveResumeDAO().get(other, id))
    }

    @Test fun aDeletedProfileCannotBeRecreatedByItsQueuedCheckpoint() {
        val removed = requireNotNull(ProfileManager.createProfile(context, "Removed viewer")).id
        val queued = repository.record(removed, item, point)
        assertTrue(ProfileManager.deleteProfile(context, removed))
        queued.blockingAwait()
        assertNull(database.streamDAO().getStreamDirect(item.serviceId, item.url))
    }

    @Test fun returningToLiveClearsTheCheckpointAndItsObsoleteRelativeState() {
        repository.record(profile, item, point).blockingAwait()
        val id = requireNotNull(repository.load(profile, item).blockingGet()).streamId
        database.streamStateDAO().upsert(StreamStateEntity(id, 30_000, profile))
        repository.record(profile, item, null).blockingAwait()
        assertNull(repository.load(profile, item).blockingGet())
        assertNull(database.streamStateDAO().getStateDirectForProfile(profile, id))
    }

    @Test fun deletingAStreamCascadesToItsLiveCheckpoints() {
        repository.record(profile, item, point).blockingAwait()
        val id = requireNotNull(repository.load(profile, item).blockingGet()).streamId
        database.openHelper.writableDatabase.execSQL("DELETE FROM streams WHERE uid = ?", arrayOf(id))
        assertNull(database.liveResumeDAO().get(profile, id))
    }
}
