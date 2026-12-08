/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.playlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

class LocalPlaylistPlaybackQueueTest {
    @Test
    fun completeQueueRetainsOrderDuplicatesAndDetachedMetadata() {
        val stream = StreamEntity(
            serviceId = 0,
            url = "https://example.test/track",
            title = "Original",
            streamType = StreamType.VIDEO_STREAM,
            duration = 100,
            uploader = "Artist"
        )
        val source = mutableListOf(
            PlaylistStreamEntry(stream, 0, 1, 0),
            PlaylistStreamEntry(stream, 0, 1, 1)
        )
        val queue = LocalPlaylistPlaybackQueue.create(source, 1)
        source.clear()
        stream.title = "Changed"
        assertEquals(2, queue.size())
        assertEquals(1, queue.index)
        assertEquals("Original", queue.getItem(0)?.title)
        assertEquals("Original", queue.item?.title)
        assertSame(queue.item, queue.getItem(1))
        assertNotSame(queue.getItem(0), queue.getItem(1))
    }
}
