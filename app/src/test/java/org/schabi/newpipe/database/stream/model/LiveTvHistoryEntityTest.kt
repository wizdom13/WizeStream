/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.database.stream.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.playqueue.PlayQueueItem

class LiveTvHistoryEntityTest {
    @Test
    fun channelRoundTripPreservesDirectPlaybackAndPresentationMetadata() {
        val channel = PlayQueueItem.liveTv(
            "World News",
            "https://tv.example/play?token=channel",
            "News & culture",
            "application/x-mpegURL",
            "https://tv.example/logo.png"
        )

        val stored = StreamEntity(channel)
        assertTrue(stored.isLiveTv)
        assertEquals(StreamEntity.SOURCE_TYPE_LIVE_TV, stored.sourceType)
        assertEquals(PlayQueueItem.LIVE_TV_SERVICE_ID, stored.serviceId)
        assertEquals(channel.localThumbnailUrl, stored.thumbnailUrl)

        val restored = stored.toPlayQueueItem()
        assertTrue(restored.isLiveTv)
        assertTrue(restored.isDirectMedia)
        assertFalse(restored.isLocalMedia)
        assertFalse(restored.isRadio)
        assertTrue(channel.isSameItem(restored))
        assertEquals(channel.title, restored.title)
        assertEquals(channel.uploader, restored.uploader)
        assertEquals(channel.mimeType, restored.mimeType)
        assertEquals(channel.localThumbnailUrl, restored.localThumbnailUrl)
        assertEquals(StreamType.LIVE_STREAM, restored.streamType)
        assertEquals(-1L, restored.duration)
    }

    @Test
    fun channelWithoutOptionalMetadataRemainsLiveTv() {
        val channel = PlayQueueItem.liveTv("Channel", "https://tv.example/live", null, null, null)

        val restored = StreamEntity(channel).toPlayQueueItem()

        assertTrue(restored.isLiveTv)
        assertEquals(channel.url, restored.url)
        assertEquals("", restored.uploader)
        assertNull(restored.mimeType)
        assertNull(restored.localThumbnailUrl)
    }
}
