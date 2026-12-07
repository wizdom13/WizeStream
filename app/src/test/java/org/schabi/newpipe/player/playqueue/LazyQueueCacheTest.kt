/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.util.SerializedCache

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class LazyQueueCacheTest {
    private val cache = SerializedCache.getInstance()

    @After
    fun cleanUp() {
        cache.clear()
    }

    @Test
    fun cacheCloneDoesNotHydrateAllHistoryItemsAndPreservesIndependentState() {
        val items = seeds(10_000)
        val original = LocalMediaPlayQueue(items, 5_000)
        original.setRecovery(5_000, 8_000)
        original.shuffle()
        val key = requireNotNull(cache.put(original, PlayQueue::class.java))
        val restored = requireNotNull(cache.take(key, PlayQueue::class.java))
        assertEquals(1, items.materializedCount())
        assertEquals(1, backing(restored).materializedCount())
        assertEquals(original.size(), restored.size())
        val selected = requireNotNull(restored.item)
        assertNotSame(original.item, selected)
        assertEquals(8_000L, selected.recoveryPosition)
        restored.unshuffle()
        assertEquals(5_000, restored.index)
        assertSame(selected, restored.item)
        assertEquals(1, backing(restored).materializedCount())

        restored.setRecovery(5_000, 12_000)
        assertEquals(8_000L, original.item!!.recoveryPosition)
        assertEquals(12_000L, selected.recoveryPosition)
        restored.getItem(9_999)
        assertEquals(2, backing(restored).materializedCount())
        assertEquals(1, items.materializedCount())
    }

    @Test
    fun ordinarySerializationStillUsesTheExistingArrayListRepresentation() {
        val queue = LocalMediaPlayQueue(seeds(20), 7)
        queue.setRecovery(7, 3_000)
        queue.shuffle()
        val key = requireNotNull(cache.put(queue, PlayQueue::class.java))
        val clone = requireNotNull(cache.take(key, PlayQueue::class.java))
        assertEquals(1, backing(clone).materializedCount())
        val restored = roundTrip(clone)
        assertTrue(streams(restored) is ArrayList<*>)
        val selected = requireNotNull(restored.item)
        restored.unshuffle()
        assertSame(selected, restored.item)
        assertEquals(7, restored.index)
        assertEquals(3_000L, selected.recoveryPosition)
        assertEquals((0 until 20).map { "https://fixture.example/$it" }, restored.streams.map { it.url })
    }

    @Test
    fun failingCompactSerializationDoesNotLeakItsModeIntoPersistentSerialization() {
        assertThrows(IOException::class.java) {
            ObjectOutputStream(ByteArrayOutputStream()).use {
                LazyQueueItems.writeForMemoryCache(it, FailingSnapshot())
            }
        }
        val restored = roundTrip(LocalMediaPlayQueue(seeds(5), 2))
        assertTrue(streams(restored) is ArrayList<*>)
        assertEquals(5, restored.size())
    }

    private fun roundTrip(queue: PlayQueue): PlayQueue {
        val output = ByteArrayOutputStream()
        ObjectOutputStream(output).use { it.writeObject(queue) }
        return ObjectInputStream(ByteArrayInputStream(output.toByteArray())).use { it.readObject() as PlayQueue }
    }

    private fun streams(queue: PlayQueue): Any = PlayQueue::class.java.getDeclaredField("streams").apply {
        isAccessible = true
    }.get(queue)

    private fun backing(queue: PlayQueue): LazyQueueItems = streams(queue) as LazyQueueItems

    private class FailingSnapshot : Serializable {
        @Suppress("unused")
        private fun writeObject(output: ObjectOutputStream) {
            throw IOException("Fixture")
        }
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
