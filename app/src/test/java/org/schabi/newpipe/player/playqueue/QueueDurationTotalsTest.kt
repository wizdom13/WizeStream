/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

class QueueDurationTotalsTest {
    @Test
    fun repeatedHeaderReadsKeepDormantHistoryItemsUnmaterialized() {
        val items = LazyQueueItems.fromSeeds(
            List(10_000) { index -> QueueItemSeed.from(stream(index, 120)) }
        )
        val queue = LocalMediaPlayQueue(items, 5_000)
        repeat(4) {
            assertEquals(QueueDurationTotals(600_000L, 1_200_000L), LazyQueueItems.durationTotals(queue.streams, queue.index))
            assertEquals(1, items.materializedCount())
        }
        assertNull(LazyQueueItems.durationTotals(queue.streams, -1))
        assertNull(LazyQueueItems.durationTotals(queue.streams, queue.size()))
        assertEquals(1, items.materializedCount())
    }

    @Test
    fun totalsFollowQueueOrderAndUpdatedLocalMetadataWithoutChangingUnknownDurations() {
        val rows = listOf(
            stream(0, 120),
            stream(1, 30).copy(sourceType = StreamEntity.SOURCE_TYPE_LOCAL, url = "content://media/1"),
            stream(2, -1)
        )
        val items = LazyQueueItems.fromSeeds(rows.map { QueueItemSeed.from(it) })
        val queue = LocalMediaPlayQueue(items, 1)
        assertEquals(QueueDurationTotals(120L, 149L), LazyQueueItems.durationTotals(queue.streams, 1))
        val local = requireNotNull(queue.item)
        assertTrue(local.applyLocalMetadata(null, null, null, 60L))
        assertEquals(QueueDurationTotals(120L, 179L), LazyQueueItems.durationTotals(queue.streams, 1))
        queue.move(1, 0)
        assertEquals(QueueDurationTotals(0L, 179L), LazyQueueItems.durationTotals(queue.streams, queue.index))
        assertEquals(1, items.materializedCount())
        assertEquals(QueueDurationTotals(120L, 149L), LazyQueueItems.durationTotals(rows.map { it.toPlayQueueItem() }, 1))
    }

    private fun stream(index: Int, duration: Long) = StreamEntity(
        serviceId = 0,
        url = "https://fixture.example/$index",
        title = "Item $index",
        streamType = StreamType.VIDEO_STREAM,
        duration = duration,
        uploader = "Channel"
    )
}
