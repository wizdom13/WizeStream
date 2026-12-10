/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

class ExhaustedQueueUnshuffleTest {
    @Test
    fun exhaustedLazyQueueRestoresOriginalOrder() {
        val rows = List(3) { index ->
            StreamEntity(
                serviceId = 0,
                url = "https://fixture.example/$index",
                title = "Stream $index",
                streamType = StreamType.VIDEO_STREAM,
                duration = 120,
                uploader = "Channel"
            )
        }
        val queue = LocalMediaPlayQueue(LazyQueueItems.fromSeeds(rows.map { QueueItemSeed.from(it) }), 2)
        queue.shuffle()
        assertTrue(queue.isShuffled)
        repeat(queue.size()) { queue.error() }
        assertEquals(null, queue.item)
        queue.unshuffle()
        assertFalse(queue.isShuffled)
        assertEquals(0, queue.index)
        assertEquals(rows.map { it.url }, queue.streams.map { it.url })
    }

    @Test
    fun emptyShuffledQueueCanRestoreOriginalOrder() {
        val queue = LocalMediaPlayQueue(LazyQueueItems.fromSeeds(emptyList()), 0)
        queue.shuffle()
        assertTrue(queue.isShuffled)
        queue.unshuffle()
        assertFalse(queue.isShuffled)
        assertTrue(queue.isEmpty)
        assertEquals(0, queue.index)
    }
}
