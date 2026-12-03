/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.profiles

import android.app.Application
import androidx.preference.PreferenceManager
import androidx.room.Room
import io.libp2p.core.crypto.KeyType
import io.libp2p.core.crypto.generateKeyPair
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.MockedConstruction
import org.mockito.Mockito.framework
import org.mockito.Mockito.mockConstruction
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.stream.model.LiveResumeEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.bookmark.PlaylistCategories
import org.schabi.newpipe.local.history.LiveResumeRepository
import org.schabi.newpipe.player.LiveResumePosition
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.sync.AndroidSyncStateRepository
import org.schabi.newpipe.sync.DeviceIdentity

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ProfileTransferLiveResumeTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null
    private lateinit var database: AppDatabase
    private lateinit var identityStorage: MockedConstruction<AndroidSyncStateRepository>
    private lateinit var source: String
    private lateinit var destination: String
    private val position = LiveResumePosition(1_800_000_000_000, 1_800_000_530_000, 1_800_000_600_000)
    private val item = PlayQueueItem(
        StreamInfo(0, "live", "https://example.org/live", "Live").apply {
            streamType = StreamType.LIVE_STREAM
            duration = -1
        }
    )

    @Before fun setup() {
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        RxJavaPlugins.setSingleSchedulerHandler { Schedulers.trampoline() }
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
        // Keep real synchronization journals and Room transactions; only replace Android Keystore I/O.
        val identity = DeviceIdentity(generateKeyPair(KeyType.ED25519).first)
        identityStorage = mockConstruction(AndroidSyncStateRepository::class.java) { repository, _ ->
            `when`(repository.loadOrCreateIdentity()).thenReturn(identity)
        }
        source = requireNotNull(ProfileManager.createProfile(context, "Source")).id
        destination = requireNotNull(ProfileManager.createProfile(context, "Destination")).id
    }

    @After fun cleanup() {
        identityStorage.close()
        databaseField.set(null, previousDatabase)
        database.close()
        RxJavaPlugins.reset()
        framework().clearInlineMocks()
    }

    @Test fun replacingProgressRemovesDestinationLiveCheckpointsWithoutChangingSource() {
        val sourcePoint = checkpoint(source, item.url, position.positionTimeMs)
        checkpoint(destination, item.url, position.positionTimeMs + 10_000)
        val destinationOnly = checkpoint(destination, "https://example.org/destination-only", position.positionTimeMs)

        assertTrue(ProfileTransfer.copy(context, source, destination, true).blockingGet())

        assertNull(database.liveResumeDAO().get(destination, sourcePoint.streamId))
        assertNull(database.liveResumeDAO().get(destination, destinationOnly.streamId))
        assertEquals(sourcePoint, database.liveResumeDAO().get(source, sourcePoint.streamId))
        assertTrue(ProfileManager.setActiveProfile(context, destination))
        assertNull(LiveResumeRepository(context).load(destination, item).blockingGet())
    }

    @Test fun mergingKeepsDestinationLivePositionsAndDoesNotCopyDeviceLocalSourcePositions() {
        val sourcePoint = checkpoint(source, item.url, position.positionTimeMs)
        val destinationPoint = checkpoint(destination, item.url, position.positionTimeMs + 10_000)
        val sourceOnly = checkpoint(source, "https://example.org/source-only", position.positionTimeMs)

        repeat(2) { assertTrue(ProfileTransfer.copy(context, source, destination, false).blockingGet()) }

        assertEquals(sourcePoint, database.liveResumeDAO().get(source, sourcePoint.streamId))
        assertEquals(destinationPoint, database.liveResumeDAO().get(destination, destinationPoint.streamId))
        assertNull(database.liveResumeDAO().get(destination, sourceOnly.streamId))
    }

    @Test fun pendingCheckpointCannotRestoreReplacedProgressAfterSwitchingBack() {
        assertTrue(ProfileManager.setActiveProfile(context, destination))
        val repository = LiveResumeRepository(context)
        repository.record(destination, item, position).blockingAwait()
        val pending = repository.record(destination, item, position.copy(positionTimeMs = position.positionTimeMs + 10_000))
        assertTrue(ProfileManager.setActiveProfile(context, source))

        assertTrue(ProfileTransfer.copy(context, source, destination, true).blockingGet())
        assertTrue(ProfileManager.setActiveProfile(context, destination))
        pending.blockingAwait()

        assertNull(repository.load(destination, item).blockingGet())
    }

    @Test fun failedReplacementRestoresDestinationLiveCheckpoint() {
        val destinationPoint = checkpoint(destination, item.url, position.positionTimeMs)
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putString(PlaylistCategories.preferenceKey(source), "malformed").commit()

        assertTrue(runCatching { ProfileTransfer.copy(context, source, destination, true).blockingGet() }.isFailure)

        assertEquals(destinationPoint, database.liveResumeDAO().get(destination, destinationPoint.streamId))
    }

    private fun checkpoint(profile: String, url: String, progress: Long): LiveResumeEntity {
        val streamId = database.streamDAO().upsert(
            StreamEntity(serviceId = 0, url = url, title = "Live", streamType = StreamType.LIVE_STREAM, duration = -1, uploader = "Channel")
        )
        return LiveResumeEntity(profile, streamId, position.presentationStartMs, progress, position.savedAtMs)
            .also { database.liveResumeDAO().upsert(it) }
    }
}
