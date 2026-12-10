/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

class QueueAutoReplacementTest {
    @Test
    fun replacingAutoQueuedTailWhileShuffledDoesNotRestoreItOnUnshuffle() {
        val queue = LocalMediaPlayQueue(seeds(2), 0)
        queue.getItem(1)!!.setAutoQueued(true)
        queue.shuffle()

        queue.append(listOf(seeds(3)[2]))
        queue.unshuffle()

        assertEquals(listOf(url(0), url(2)), queue.streams.map { it.url })
        assertEquals(url(0), queue.item?.url)
    }

    @Test
    fun replacingPreviouslyVisitedAutoQueuedTailPrunesPreviousNavigation() {
        val queue = LocalMediaPlayQueue(seeds(3), 0)
        queue.getItem(2)!!.setAutoQueued(true)
        queue.index = 1
        queue.index = 2
        queue.index = 0

        queue.append(listOf(seeds(4)[3]))

        assertTrue(queue.previous())
        assertEquals(url(1), queue.item?.url)
        assertTrue(queue.previous())
        assertEquals(url(0), queue.item?.url)
        assertFalse(queue.previous())
    }

    @Test
    fun replacingSelectedAutoQueuedTailRecordsNewSelection() {
        val queue = LocalMediaPlayQueue(seeds(2), 0)
        queue.getItem(1)!!.setAutoQueued(true)
        queue.index = 1

        queue.append(listOf(seeds(3)[2]))

        assertEquals(url(2), queue.item?.url)
        assertTrue(queue.previous())
        assertEquals(url(0), queue.item?.url)
        assertFalse(queue.previous())
    }

    private fun url(index: Int): String = "https://fixture.example/$index"

    private fun seeds(count: Int): LazyQueueItems = LazyQueueItems.fromSeeds(
        List(count) { index ->
            QueueItemSeed.from(
                StreamEntity(
                    serviceId = 0,
                    url = url(index),
                    title = "Stream $index",
                    streamType = StreamType.VIDEO_STREAM,
                    duration = 120,
                    uploader = "Channel"
                )
            )
        }
    )
}
