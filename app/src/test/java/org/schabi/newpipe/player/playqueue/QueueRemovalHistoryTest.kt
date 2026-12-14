/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

class QueueRemovalHistoryTest {
    @Test
    fun removingRepeatedlyVisitedItemDoesNotLeaveStalePreviousSelection() {
        val queue = LocalMediaPlayQueue(seeds(4), 0)
        queue.index = 1
        queue.index = 0
        queue.index = 2
        queue.remove(0)

        assertEquals("https://fixture.example/2", queue.item?.url)
        assertTrue(queue.previous())
        assertEquals("https://fixture.example/1", queue.item?.url)
        assertFalse(queue.previous())
    }

    @Test
    fun removingUnvisitedItemDoesNotDuplicateCurrentHistory() {
        val items = seeds(10_000)
        val queue = LocalMediaPlayQueue(items, 0)
        queue.index = 1
        queue.remove(9_999)

        assertTrue(queue.previous())
        assertEquals("https://fixture.example/0", queue.item?.url)
        assertFalse(queue.previous())
        // Removing an unvisited slot must not hydrate a third playback item.
        assertEquals(2, items.materializedCount())
    }

    private fun seeds(count: Int): LazyQueueItems = LazyQueueItems.fromSeeds(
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
    )
}
