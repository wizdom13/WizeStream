/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.recovery.QueueSnapshot

class LazyQueueItemsTest {
    @Test
    fun largeQueueKeepsIdentityAndDoesNotHydrateOnPositionLookupOrRejectedCheckpoint() {
        val items = seeds(10_000)
        val queue = LocalMediaPlayQueue(items, 5_000)
        assertEquals(10_000, queue.size())
        assertEquals(1, items.materializedCount())
        val selected = requireNotNull(queue.item)
        assertEquals("https://fixture.example/5000", selected.url)
        assertSame(selected, queue.getItem(5_000))
        assertEquals(5_000, queue.indexOf(selected))
        assertTrue(queue.equalStreams(queue))
        assertEquals(null, QueueSnapshot.capture(queue, "fixture", 0, 0))
        assertEquals(1, items.materializedCount())
        queue.shuffle()
        assertSame(selected, queue.item)
        assertEquals(0, queue.index)
        assertEquals(1, items.materializedCount())
        queue.unshuffle()
        assertEquals(5_000, queue.index)
        assertSame(selected, queue.item)
        assertEquals(1, items.materializedCount())
    }

    @Test
    fun editsKeepMaterializedItemStateAndOriginalSelectionSnapshot() {
        val items = seeds(300)
        val queue = LocalMediaPlayQueue(items, 100)
        val selected = requireNotNull(queue.item)
        queue.setRecovery(100, 1234)
        queue.move(100, 250)
        assertSame(selected, queue.getItem(250))
        assertEquals(1234L, selected.recoveryPosition)
        assertEquals(250, queue.indexOf(selected))
        queue.index = 251
        assertTrue(queue.previous())
        assertSame(selected, queue.item)
        queue.remove(0)
        assertEquals(249, queue.indexOf(selected))
        assertSame(selected, queue.item)
        val appended = requireNotNull(items[0])
        queue.append(listOf(appended))
        assertSame(appended, queue.getItem(queue.size() - 1))
        assertFalse(queue.isEmpty)
    }

    @Test
    fun serializationRestoresTheCompleteQueueAndSharedCurrentItemIdentity() {
        val queue = LocalMediaPlayQueue(seeds(30), 13)
        queue.setRecovery(13, 5000)
        queue.shuffle()
        val serialized = ByteArrayOutputStream().also { output ->
            ObjectOutputStream(output).use { it.writeObject(queue) }
        }.toByteArray()
        val restored = ObjectInputStream(ByteArrayInputStream(serialized)).use { it.readObject() as LocalMediaPlayQueue }
        assertEquals(30, restored.size())
        assertEquals("https://fixture.example/13", restored.item?.url)
        assertEquals(5000L, restored.item?.recoveryPosition)
        val current = requireNotNull(restored.item)
        restored.unshuffle()
        assertSame(current, restored.item)
        assertEquals(13, restored.index)
        assertEquals((0 until 30).map { "https://fixture.example/$it" }, restored.streams.map { it.url })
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
                    uploader = "Channel",
                    thumbnailUrl = "https://fixture.example/art/$index"
                )
            )
        }
    )
}
