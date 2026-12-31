package org.schabi.newpipe.database.playlist

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.playlist.LocalPlaylistPlaybackQueue
import org.schabi.newpipe.player.recovery.QueueEntry

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PlaylistStreamEntryTest {
    @Test
    fun duplicateEntriesRetainIndependentModesThroughQueueRecovery() {
        val stream = StreamEntity(
            serviceId = 0,
            url = "https://example.com/video",
            title = "Video",
            streamType = StreamType.VIDEO_STREAM,
            duration = 60,
            uploader = "Artist"
        )
        val entry = PlaylistStreamEntry(stream, 0, 1, 0)
        val marked = entry.copy(joinIndex = 1, audioOnly = true)
        val queue = LocalPlaylistPlaybackQueue.create(listOf(marked, entry), 0)
        val modes = (0..1).map {
            QueueEntry.parse(QueueEntry.from(requireNotNull(queue.getItem(it))).json()).item().playlistAudioOnly
        }
        assertEquals(listOf(true, false), modes)
    }

    @Test
    fun toStreamInfoItemCarriesStoredUploaderAvatar() {
        val stream = StreamEntity(
            serviceId = ServiceList.YouTube.serviceId,
            url = "https://youtube.com/watch?v=abcdefghijk",
            title = "Video",
            streamType = StreamType.VIDEO_STREAM,
            duration = 60,
            uploader = "Uploader",
            uploaderUrl = "https://youtube.com/channel/test",
            uploaderAvatarUrl = "https://example.com/avatar.jpg"
        )
        val entry = PlaylistStreamEntry(
            streamEntity = stream,
            progressMillis = 0,
            streamId = 1,
            joinIndex = 0
        )

        assertEquals(
            "https://example.com/avatar.jpg",
            entry.toStreamInfoItem().uploaderAvatarUrl
        )
    }
}
