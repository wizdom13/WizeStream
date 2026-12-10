/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

class QueueExhaustedPreviousTest {
    @Test
    fun previousRestoresLastVisitedItemAfterExhaustion() {
        val queue = queue(3)
        queue.index = 1
        queue.index = 2
        queue.error()
        assertNull(queue.item)

        assertTrue(queue.previous())
        assertEquals("https://fixture.example/2", queue.item?.url)
        assertTrue(queue.previous())
        assertEquals("https://fixture.example/1", queue.item?.url)
        assertTrue(queue.previous())
        assertEquals("https://fixture.example/0", queue.item?.url)
        assertFalse(queue.previous())
    }

    @Test
    fun previousRecoversSingleItemAfterExhaustion() {
        val queue = queue(1)
        queue.error()
        assertNull(queue.item)

        assertTrue(queue.previous())
        assertEquals("https://fixture.example/0", queue.item?.url)
        assertFalse(queue.previous())
    }

    @Test
    fun emptyQueueHasNoPreviousSelection() {
        val queue = queue(0)
        queue.error()
        assertFalse(queue.previous())
        assertNull(queue.item)
    }

    private fun queue(count: Int): LocalMediaPlayQueue = LocalMediaPlayQueue(
        LazyQueueItems.fromSeeds(
            List(count) { index ->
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
