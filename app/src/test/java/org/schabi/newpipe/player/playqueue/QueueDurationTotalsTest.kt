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

    @Test
    fun remotePrefixTracksEveryOrderChangeAndKeepsCopiesIndependent() {
        val items = LazyQueueItems.fromSeeds(
            listOf(stream(0, 10), stream(1, -1), stream(2, 30)).map { QueueItemSeed.from(it) }
        )
        val view = items.readOnlyView()
        assertEquals(QueueDurationTotals(9L, 39L), LazyQueueItems.durationTotals(view, 2))
        assertEquals(0, items.materializedCount())
        val copy = items.copyForQueue()
        assertEquals(QueueDurationTotals(10L, 39L), LazyQueueItems.durationTotals(copy, 1))

        items.add(1, stream(3, 20).toPlayQueueItem())
        assertEquals(QueueDurationTotals(30L, 59L), LazyQueueItems.durationTotals(view, 2))
        items[0] = stream(4, 5).toPlayQueueItem()
        assertEquals(QueueDurationTotals(25L, 54L), LazyQueueItems.durationTotals(view, 2))
        items.removeAt(2)
        assertEquals(QueueDurationTotals(25L, 55L), LazyQueueItems.durationTotals(view, 2))
        LazyQueueItems.appendQueueItems(items, copy)
        assertEquals(QueueDurationTotals(55L, 94L), LazyQueueItems.durationTotals(view, 3))
        assertEquals(QueueDurationTotals(10L, 39L), LazyQueueItems.durationTotals(copy, 1))

        items.shuffleSlots()
        val firstDuration = items[0].duration
        assertEquals(QueueDurationTotals(firstDuration, 94L), LazyQueueItems.durationTotals(view, 1))
    }

    @Test
    fun addingAndRemovingLocalSlotsNeverCachesMutableDuration() {
        val items = LazyQueueItems.fromSeeds(listOf(QueueItemSeed.from(stream(0, 120))))
        assertEquals(QueueDurationTotals(0L, 120L), LazyQueueItems.durationTotals(items, 0))
        val local = stream(1, 30).copy(sourceType = StreamEntity.SOURCE_TYPE_LOCAL, url = "content://media/1")
            .toPlayQueueItem()
        items.add(local)
        assertEquals(QueueDurationTotals(120L, 150L), LazyQueueItems.durationTotals(items, 1))
        assertTrue(local.applyLocalMetadata(null, null, null, 60L))
        assertEquals(QueueDurationTotals(120L, 180L), LazyQueueItems.durationTotals(items, 1))
        items.removeAt(1)
        assertEquals(QueueDurationTotals(0L, 120L), LazyQueueItems.durationTotals(items, 0))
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
