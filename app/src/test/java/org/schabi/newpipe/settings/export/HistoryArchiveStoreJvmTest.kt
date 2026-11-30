/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import android.app.Application
import androidx.room.Room
import java.time.OffsetDateTime
import org.junit.After
import org.junit.Assert.assertEquals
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
class HistoryArchiveStoreJvmTest {
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun exportingAndMergingManuallyMarkedItemsPreservesZeroViewsAndProfileIsolation() {
        val remoteId = database.streamDAO().insert(
            StreamEntity(
                serviceId = 0,
                url = "https://example.com/marked",
                title = "Marked video",
                streamType = StreamType.VIDEO_STREAM,
                duration = 120,
                uploader = "Creator"
            )
        )
        val localId = database.streamDAO().insert(
            StreamEntity(
                serviceId = -1,
                url = "content://media/external/audio/media/42",
                title = "Marked local track",
                streamType = StreamType.AUDIO_STREAM,
                duration = 180,
                uploader = "Artist",
                sourceType = "LOCAL"
            )
        )
        val date = OffsetDateTime.parse("2026-11-30T10:00:00Z")
        // These are the valid zero-view rows created by Mark as watched before any playback.
        database.streamHistoryDAO().insert(StreamHistoryEntity(remoteId, date, 0, "source"))
        database.streamHistoryDAO().insert(StreamHistoryEntity(localId, date.plusSeconds(1), 0, "source"))
        database.streamHistoryDAO().insert(StreamHistoryEntity(remoteId, date, 7, "unrelated"))

        val source = HistoryArchiveStore(database, "source")
        val exported = source.export()
        assertEquals(listOf(0L, 0L), exported.watches.map { it.repeatCount })
        assertEquals(listOf(0, -1), exported.watches.map { it.serviceId })
        val decoded = HistoryArchiveCodec.decode(HistoryArchiveCodec.encode(exported).byteInputStream())
        val recordedCounts = mutableListOf<Long>()
        val destination = HistoryArchiveStore(database, "destination", recordWatch = { _, _, count -> recordedCounts.add(count) })

        assertEquals(2, destination.merge(decoded))
        assertEquals(exported, destination.export())
        assertEquals(listOf(0L, 0L), recordedCounts)
        assertEquals(0, destination.merge(decoded))
        assertEquals(listOf(0L, 0L), recordedCounts)
        assertEquals(exported, source.export())
        assertEquals(listOf(7L), HistoryArchiveStore(database, "unrelated").export().watches.map { it.repeatCount })
    }

    @Test
    fun liveTvArchiveImportsPlayableChannelsIntoOnlyTheSelectedProfile() {
        val channel = PlayQueueItem.liveTv(
            "World News",
            "https://tv.example/play?token=channel",
            "News & culture",
            "application/x-mpegURL",
            "https://tv.example/logo.png"
        )
        val channelId = database.streamDAO().upsert(StreamEntity(channel))
        val date = OffsetDateTime.parse("2026-11-30T10:00:00Z")
        database.streamHistoryDAO().insert(StreamHistoryEntity(channelId, date, 2, "source"))
        database.streamHistoryDAO().insert(StreamHistoryEntity(channelId, date, 7, "unrelated"))
        val exported = HistoryArchiveStore(database, "source").export()
        val decoded = HistoryArchiveCodec.decode(HistoryArchiveCodec.encode(exported).byteInputStream())

        // A separate database exercises restoration of metadata, not reuse of the source row.
        val restoredDatabase = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val existingId = restoredDatabase.streamDAO().insert(
                StreamEntity(
                    serviceId = 0,
                    url = "https://example.com/existing",
                    title = "Existing video",
                    streamType = StreamType.VIDEO_STREAM,
                    duration = 120,
                    uploader = "Creator"
                )
            )
            restoredDatabase.streamHistoryDAO().insert(StreamHistoryEntity(existingId, date.minusSeconds(1), 3, "destination"))
            restoredDatabase.streamHistoryDAO().insert(StreamHistoryEntity(existingId, date, 9, "other-profile"))
            val recordedCounts = mutableListOf<Long>()
            val destination = HistoryArchiveStore(restoredDatabase, "destination", recordWatch = { _, _, count -> recordedCounts.add(count) })
            val existing = destination.export()
            val otherProfile = HistoryArchiveStore(restoredDatabase, "other-profile").export()

            assertEquals(1, destination.merge(decoded))
            assertEquals(0, destination.merge(decoded))
            assertEquals(listOf(2L), recordedCounts)
            assertEquals((existing.watches + exported.watches).toSet(), destination.export().watches.toSet())
            assertEquals(otherProfile, HistoryArchiveStore(restoredDatabase, "other-profile").export())

            val restored = requireNotNull(restoredDatabase.streamDAO().getStreamDirect(channel.serviceId, channel.url)).toPlayQueueItem()
            assertTrue(restored.isLiveTv)
            assertTrue(channel.isSameItem(restored))
            assertEquals(channel.title, restored.title)
            assertEquals(channel.uploader, restored.uploader)
            assertEquals(channel.mimeType, restored.mimeType)
            assertEquals(channel.localThumbnailUrl, restored.localThumbnailUrl)
        } finally {
            restoredDatabase.close()
        }

        assertEquals(exported, HistoryArchiveStore(database, "source").export())
        assertEquals(listOf(7L), HistoryArchiveStore(database, "unrelated").export().watches.map { it.repeatCount })
    }
}
