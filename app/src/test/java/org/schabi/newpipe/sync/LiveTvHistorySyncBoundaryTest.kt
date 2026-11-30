/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.sync

import android.app.Application
import androidx.room.Room
import io.libp2p.core.crypto.KeyType
import io.libp2p.core.crypto.generateKeyPair
import java.time.OffsetDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.playqueue.PlayQueueItem

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LiveTvHistorySyncBoundaryTest {
    private lateinit var phoneDatabase: AppDatabase
    private lateinit var tabletDatabase: AppDatabase

    @Before
    fun setUp() {
        phoneDatabase = newDatabase()
        tabletDatabase = newDatabase()
    }

    @After
    fun tearDown() {
        phoneDatabase.close()
        tabletDatabase.close()
    }

    @Test
    fun liveTvStaysInLocalHistoryWhileOrdinaryWatchEventsStillSynchronize() {
        val channel = PlayQueueItem.liveTv("Channel", "https://tv.example/live", "News", "application/x-mpegURL", null)
        val channelId = phoneDatabase.streamDAO().upsert(StreamEntity(channel))
        val remote = StreamEntity(
            serviceId = 0,
            url = "https://example.com/watch",
            title = "Video",
            streamType = StreamType.VIDEO_STREAM,
            duration = 120,
            uploader = "Creator"
        )
        val remoteId = phoneDatabase.streamDAO().upsert(remote)
        val date = OffsetDateTime.parse("2026-11-30T10:00:00Z")
        phoneDatabase.streamHistoryDAO().insert(StreamHistoryEntity(channelId, date, 2))
        phoneDatabase.streamHistoryDAO().insert(StreamHistoryEntity(remoteId, date, 3))
        val phoneStore = RoomHistorySyncStore(phoneDatabase, newPeerId())
        val tabletStore = RoomHistorySyncStore(tabletDatabase, newPeerId())

        phoneStore.recordWatchEvent(channelId, date.toInstant().toEpochMilli(), 1)
        phoneStore.recordProgress(channelId, 15_000, date.toInstant().toEpochMilli())
        phoneStore.recordWatchStreamDelete(channelId)
        assertTrue(phoneDatabase.historySyncDAO().getOriginStates(HistorySyncCategory.WATCH.name).isEmpty())

        phoneStore.reconcileLocal(HistorySyncCategory.WATCH)
        val batch = phoneStore.getPendingChanges(HistorySyncCategory.WATCH, tabletStore.localPeerId, MAX_HISTORY_CHANGES_PER_BATCH)
        assertFalse(batch.hasMore)
        assertEquals(1, batch.changes.size)
        HistorySyncValidation.validateChanges(HistorySyncCategory.WATCH, batch.changes)
        tabletStore.applyChanges(HistorySyncCategory.WATCH, batch.changes)

        assertNull(tabletDatabase.streamDAO().getStreamDirect(channel.serviceId, channel.url))
        assertEquals(listOf(remote.serviceId), tabletDatabase.streamDAO().getAll().blockingFirst().map { it.serviceId })
        assertEquals(3L, tabletDatabase.streamHistoryDAO().getAllDirect().single().repeatCount)
        assertEquals(2L, requireNotNull(phoneDatabase.streamHistoryDAO().getLatestEntry(channelId)).repeatCount)
    }

    private fun newDatabase(): AppDatabase = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
        .allowMainThreadQueries().build()

    private fun newPeerId(): String = DeviceIdentity(generateKeyPair(KeyType.ED25519).first).peerId.toBase58()
}
