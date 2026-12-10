/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

class QueueReorderHistoryTest {
    @Test
    fun shuffleDoesNotRecordCurrentItemTwice() {
        val queue = queue()
        queue.index = 1
        val current = queue.item
        queue.shuffle()
        assertEquals(current, queue.item)
        assertTrue(queue.previous())
        assertEquals("https://fixture.example/0", queue.item?.url)
        assertFalse(queue.previous())
    }

    @Test
    fun restoringOrderDoesNotRecordCurrentItemTwice() {
        val queue = queue()
        queue.index = 1
        val current = queue.item
        queue.shuffle()
        queue.unshuffle()
        assertEquals(current, queue.item)
        assertTrue(queue.previous())
        assertEquals("https://fixture.example/0", queue.item?.url)
        assertFalse(queue.previous())
    }

    private fun queue(): LocalMediaPlayQueue = LocalMediaPlayQueue(
        LazyQueueItems.fromSeeds(
            List(4) { index ->
                QueueItemSeed.from(
                    StreamEntity(
                        serviceId = 0,
                        url = "https://fixture.example/$index",
                        title = "Stream $index",
                        streamType = StreamType.VIDEO_STREAM,
                        duration = 120,
                        uploader = "Channel"
                    )
                )
            }
        ),
        0
    )
}
