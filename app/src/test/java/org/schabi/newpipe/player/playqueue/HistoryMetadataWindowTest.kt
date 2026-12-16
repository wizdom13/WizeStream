/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

class HistoryMetadataWindowTest {
    private fun seed(index: Int, title: String = "🎶 موسيقى $index") = QueueItemSeed.from(
        StreamEntity(
            serviceId = 0,
            url = "https://example.org/$index",
            title = title,
            streamType = StreamType.VIDEO_STREAM,
            duration = 123,
            uploader = "Music",
            uploaderUrl = "",
            thumbnailUrl = null
        )
    )

    @Test
    fun randomAccessEvictsPagesWithoutLosingMetadata() {
        val window = HistoryMetadataWindow()
        val rows = mutableListOf<QueueItemSeed>()
        val longTitle = "z".repeat(70_000)
        window.pack(List(500) { seed(it) } + seed(500, longTitle)) { rows.add(it) }
        assertEquals(0, window.retainedBytes())
        for (index in listOf(0, 64, 128, 192, 256, 499, 0)) {
            val details = rows[index].details()
            assertEquals("🎶 موسيقى $index", details.title)
            assertEquals("", details.uploaderUrl)
            assertEquals(null, details.thumbnailUrl)
            assertTrue(window.retainedBytes() in 1..(3 * 64 * 1024))
        }
        assertEquals(longTitle, rows.last().details().title)
    }

    @Test
    fun scrollingAcrossOneHundredThousandItemsOnlyRetainsInteractedSlots() {
        val builder = LazyQueueItems.SeedBuilder(100_000)
        repeat(500) { page -> builder.addPage(List(200) { seed(page * 200 + it) }) }
        val items = builder.build()
        val view = items.readOnlyView()
        for (index in items.indices step 97) {
            assertEquals("🎶 موسيقى $index", LazyQueueItems.bindRow(view, index).preview.title)
        }
        val bound = LazyQueueItems.bindRow(view, 66_999)
        LazyQueueItems.moveQueueItem(items, 66_999, 0)
        assertEquals(0, items.materializedCount())
        assertSame(bound.selectedItem(), items[0])
        assertEquals("🎶 موسيقى 66999", items[0].title)
        assertEquals(1, items.materializedCount())
    }

    @Test
    fun progressiveHistoryPagesShareOneBoundedDecompressionCache() {
        val window = HistoryMetadataWindow()
        val items = LazyQueueItems.fromPackedSeeds(emptyList(), window)
        repeat(500) { page ->
            val from = page * 200
            val fetched = LazyQueueItems.fromPackedSeeds(List(200) { seed(from + it) }, window)
            LazyQueueItems.appendQueueItems(items, fetched)
            assertEquals("🎶 موسيقى $from", LazyQueueItems.bindRow(items, from).preview.title)
            assertTrue(window.retainedBytes() in 1..(HistoryMetadataWindow.MAX_PAGES * HistoryMetadataWindow.PAGE_BYTES))
        }
        assertEquals(100_000, items.size)
        assertEquals(0, items.materializedCount())
        for (index in listOf(0, 67_000, 99_999, 200)) {
            assertEquals("🎶 موسيقى $index", LazyQueueItems.bindRow(items, index).preview.title)
            assertTrue(window.retainedBytes() <= HistoryMetadataWindow.MAX_PAGES * HistoryMetadataWindow.PAGE_BYTES)
        }
        assertEquals(0, items.materializedCount())
    }

    @Test
    fun compactCopyRebuildsWindowAndDiskStateKeepsLegacyList() {
        val builder = LazyQueueItems.SeedBuilder(1_000)
        repeat(5) { page -> builder.addPage(List(200) { seed(page * 200 + it) }) }
        val items = builder.build()
        items[0]
        for (memory in listOf(true, false)) {
            val bytes = ByteArrayOutputStream()
            ObjectOutputStream(bytes).use {
                if (memory) {
                    LazyQueueItems.writeForMemoryCache(it, items)
                } else {
                    LazyQueueItems.writeForStateCache(it, items)
                }
            }
            val copy = ObjectInputStream(ByteArrayInputStream(bytes.toByteArray())).use { it.readObject() }
            if (memory) {
                assertEquals(1, (copy as LazyQueueItems).materializedCount())
            } else {
                assertTrue(copy is ArrayList<*>)
            }
            assertEquals("🎶 موسيقى 999", ((copy as List<*>)[999] as PlayQueueItem).title)
            assertEquals(1, items.materializedCount())
        }
    }
}
