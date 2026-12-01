/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.sync

import android.app.Application
import androidx.room.Room
import io.libp2p.core.crypto.KeyType
import io.libp2p.core.crypto.generateKeyPair
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.stream.model.LiveResumeEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.LiveResumeRepository
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LiveResumeHistorySyncTest {
    private lateinit var phone: AppDatabase
    private lateinit var tablet: AppDatabase
    private lateinit var phoneStore: RoomHistorySyncStore
    private lateinit var tabletStore: RoomHistorySyncStore
    private var phoneStream = 0L
    private var tabletStream = 0L
    private val profile = ProfileManager.DEFAULT_PROFILE_ID

    @Before fun setup() {
        phone = database()
        tablet = database()
        phoneStore = RoomHistorySyncStore(phone, peer())
        tabletStore = RoomHistorySyncStore(tablet, peer())
        phoneStream = phone.streamDAO().upsert(stream())
        tabletStream = tablet.streamDAO().upsert(stream())
        checkpoint()
    }

    @After fun cleanup() {
        phone.close()
        tablet.close()
    }

    @Test fun ordinaryWatchSyncDoesNotExportOrErasePrivateLivePositions() {
        tabletStore.reconcileLocal(HistorySyncCategory.WATCH)
        assertTrue(tabletStore.getPendingChanges(HistorySyncCategory.WATCH, phoneStore.localPeerId, MAX_HISTORY_CHANGES_PER_BATCH).changes.isEmpty())
        phoneStore.recordWatchEvent(phoneStream, 1_800_000_600_000, 1)
        transfer()
        assertNotNull(tablet.liveResumeDAO().get(profile, tabletStream))
        assertTrue(tablet.streamStateDAO().getAllDirect().isEmpty())
    }

    @Test fun incomingPlaybackClearAlsoCoversCheckpointOnlyStreamsAndInvalidatesPendingResume() {
        val other = "11111111-1111-4111-8111-111111111111"
        tablet.liveResumeDAO().upsert(checkpoint().copy(profileId = other))
        val generation = LiveResumeRepository.generation(profile)
        phoneStore.recordProgressAllDelete(profile)
        transfer()
        assertNull(tablet.liveResumeDAO().get(profile, tabletStream))
        assertNotNull(tablet.liveResumeDAO().get(other, tabletStream))
        assertTrue(LiveResumeRepository.generation(profile) > generation)
    }

    @Test fun incomingUnwatchClearsOnlyTheAffectedSourceAndDoesNotRepeatOnDuplicateBatches() {
        val unrelated = tablet.streamDAO().upsert(stream().copy(uid = 0, url = "https://example.org/other"))
        tablet.liveResumeDAO().upsert(checkpoint().copy(streamId = unrelated))
        phoneStore.recordWatchStreamDelete(profile, phoneStream)
        transfer()
        assertNull(tablet.liveResumeDAO().get(profile, tabletStream))
        assertNotNull(tablet.liveResumeDAO().get(profile, unrelated))
        checkpoint()
        transfer()
        assertNotNull(tablet.liveResumeDAO().get(profile, tabletStream))
    }

    @Test fun previouslyAppliedGlobalTombstoneDoesNotClearANewerLocalCheckpointOnWatchUpdates() {
        phoneStore.recordProgressAllDelete(profile)
        transfer()
        val fresh = checkpoint()
        phoneStore.recordWatchEvent(phoneStream, 1_800_000_700_000, 1)
        transfer()
        assertEquals(fresh, tablet.liveResumeDAO().get(profile, tabletStream))
    }

    private fun checkpoint(): LiveResumeEntity = LiveResumeEntity(profile, tabletStream, 1_800_000_000_000, 1_800_000_530_000, 1_800_000_600_000)
        .also { tablet.liveResumeDAO().upsert(it) }

    private fun transfer() {
        val batch = phoneStore.getPendingChanges(HistorySyncCategory.WATCH, tabletStore.localPeerId, MAX_HISTORY_CHANGES_PER_BATCH)
        tabletStore.applyChanges(HistorySyncCategory.WATCH, batch.changes)
    }

    private fun stream() = StreamEntity(serviceId = 0, url = "https://example.org/live", title = "Live", streamType = StreamType.LIVE_STREAM, duration = -1, uploader = "Channel")
    private fun database(): AppDatabase = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java).allowMainThreadQueries().build()
    private fun peer() = DeviceIdentity(generateKeyPair(KeyType.ED25519).first).peerId.toBase58()
}
