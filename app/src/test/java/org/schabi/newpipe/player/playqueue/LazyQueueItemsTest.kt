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
    fun dormantLiveDurationsMatchMaterializedQueueItems() {
        val rows = listOf(
            StreamEntity(
                serviceId = 0,
                url = "https://fixture.example/video",
                title = "Video",
                streamType = StreamType.VIDEO_STREAM,
                duration = 120,
                uploader = "Channel"
            ),
            StreamEntity(
                serviceId = 0,
                url = "https://fixture.example/radio#station",
                title = "Radio",
                streamType = StreamType.AUDIO_LIVE_STREAM,
                duration = 90,
                uploader = "Radio",
                sourceType = StreamEntity.SOURCE_TYPE_RADIO
            ),
            StreamEntity(
                serviceId = 0,
                url = "https://fixture.example/tv",
                title = "TV",
                streamType = StreamType.LIVE_STREAM,
                duration = 60,
                uploader = "TV",
                sourceType = StreamEntity.SOURCE_TYPE_LIVE_TV
            )
        )
        val lazy = LazyQueueItems.fromSeeds(rows.map { QueueItemSeed.from(it) })
        val eager = rows.map { it.toPlayQueueItem() }
        val expected = QueueDurationTotals(119L, 118L)
        assertEquals(expected, LazyQueueItems.durationTotals(eager, 2))
        assertEquals(expected, LazyQueueItems.durationTotals(lazy, 2))
        assertEquals(0, lazy.materializedCount())

        assertEquals(-1L, lazy[1].duration)
        assertEquals(-1L, lazy[2].duration)
        assertEquals(expected, LazyQueueItems.durationTotals(lazy, 2))
        assertEquals(2, lazy.materializedCount())
    }

    @Test
    fun comparingDistinctLargeQueuesDoesNotMaterializeDormantItems() {
        val first = seeds(10_000)
        val second = seeds(10_000)
        val firstQueue = LocalMediaPlayQueue(first, 5_000)
        val secondQueue = LocalMediaPlayQueue(second, 2_000)
        assertTrue(firstQueue.equalStreams(secondQueue))
        assertTrue(secondQueue.equalStreams(firstQueue))
        assertFalse(firstQueue.equalStreamsAndIndex(secondQueue))
        assertEquals(1, first.materializedCount())
        assertEquals(1, second.materializedCount())
        secondQueue.move(2_000, 2_001)
        assertFalse(firstQueue.equalStreams(secondQueue))
        assertEquals(1, first.materializedCount())
        assertEquals(1, second.materializedCount())
    }

    @Test
    fun comparingLargeReadOnlyViewsDoesNotMaterializeDormantSlots() {
        val items = seeds(67_000)
        val copy = items.copyForQueue()
        assertTrue(items.sameStreams(items.readOnlyView()))
        assertTrue(items.sameStreams(copy.readOnlyView()))
        assertEquals(0, items.materializedCount())

        copy[66_999] = copy[66_998]
        val materialized = items.materializedCount()
        assertFalse(items.sameStreams(copy.readOnlyView()))
        assertFalse(copy.sameStreams(items.readOnlyView()))
        assertEquals(materialized, items.materializedCount())
    }

    @Test
    fun comparingDistinctReadOnlyViewsUsesCompactIdentities() {
        val first = seeds(10_000)
        val second = seeds(10_000)
        assertTrue(first.sameStreams(second.readOnlyView()))
        assertEquals(0, first.materializedCount())
        assertEquals(0, second.materializedCount())
    }

    @Test
    fun compactIdentitiesMatchMaterializedDirectMediaAndRemoteItems() {
        val rows = listOf(
            StreamEntity(serviceId = 0, url = "https://fixture.example/video", title = "Video", streamType = StreamType.VIDEO_STREAM, duration = 120, uploader = "Channel"),
            StreamEntity(serviceId = 0, url = "content://media/1", title = "Local", streamType = StreamType.AUDIO_STREAM, duration = 120, uploader = "Artist", sourceType = StreamEntity.SOURCE_TYPE_LOCAL),
            StreamEntity(serviceId = 0, url = "https://fixture.example/radio#station", title = "Radio", streamType = StreamType.AUDIO_LIVE_STREAM, duration = -1, uploader = "Radio", sourceType = StreamEntity.SOURCE_TYPE_RADIO),
            StreamEntity(serviceId = 0, url = "https://fixture.example/tv", title = "TV", streamType = StreamType.LIVE_STREAM, duration = -1, uploader = "TV", sourceType = StreamEntity.SOURCE_TYPE_LIVE_TV)
        )
        val lazyItems = LazyQueueItems.fromSeeds(rows.map { QueueItemSeed.from(it) })
        val lazyQueue = LocalMediaPlayQueue(lazyItems, 0)
        val eagerQueue = LocalMediaPlayQueue(rows.map { it.toPlayQueueItem() }, 0)
        assertTrue(lazyQueue.equalStreams(eagerQueue))
        assertTrue(eagerQueue.equalStreams(lazyQueue))
        assertEquals(1, lazyItems.materializedCount())
    }

    @Test
    fun matchingRemoteUrlsScansLargeHistoryWithoutHydratingDormantSlots() {
        val items = seeds(67_000)
        val requested = setOf(
            "https://fixture.example/0",
            "https://fixture.example/66999",
            "https://fixture.example/missing"
        )
        val expected = requested - "https://fixture.example/missing"
        items[0]

        assertEquals(expected, LazyQueueItems.matchingRemoteUrls(items.readOnlyView(), 0, requested))
        assertEquals(expected, LazyQueueItems.matchingRemoteUrls(items, -1, requested))
        assertTrue(LazyQueueItems.matchingRemoteUrls(items, 1, requested).isEmpty())
        assertTrue(LazyQueueItems.matchingRemoteUrls(items, 0, emptySet()).isEmpty())
        assertEquals(1, items.materializedCount())
    }

    @Test
    fun matchingRemoteUrlsPreservesServiceAndSourceFilteringAcrossStorageTypes() {
        val rows = listOf(
            StreamEntity(serviceId = 0, url = "https://fixture.example/video", title = "Video", streamType = StreamType.VIDEO_STREAM, duration = 120, uploader = "Channel"),
            StreamEntity(serviceId = 1, url = "https://fixture.example/other", title = "Other", streamType = StreamType.VIDEO_STREAM, duration = 120, uploader = "Channel"),
            StreamEntity(serviceId = 0, url = "content://media/1", title = "Local", streamType = StreamType.AUDIO_STREAM, duration = 120, uploader = "Artist", sourceType = StreamEntity.SOURCE_TYPE_LOCAL),
            StreamEntity(serviceId = 0, url = "https://fixture.example/radio#station", title = "Radio", streamType = StreamType.AUDIO_LIVE_STREAM, duration = -1, uploader = "Radio", sourceType = StreamEntity.SOURCE_TYPE_RADIO),
            StreamEntity(serviceId = 0, url = "https://fixture.example/tv", title = "TV", streamType = StreamType.LIVE_STREAM, duration = -1, uploader = "TV", sourceType = StreamEntity.SOURCE_TYPE_LIVE_TV)
        )
        val requested = rows.map { it.url }.toSet() + "https://fixture.example/radio"
        val lazy = LazyQueueItems.fromSeeds(rows.map { QueueItemSeed.from(it) })
        val eager = rows.map { it.toPlayQueueItem() }
        lazy[1]

        for (items in listOf(lazy, lazy.readOnlyView(), eager)) {
            assertEquals(setOf(rows[0].url), LazyQueueItems.matchingRemoteUrls(items, 0, requested))
            assertEquals(setOf(rows[1].url), LazyQueueItems.matchingRemoteUrls(items, 1, requested))
            assertEquals(
                setOf(rows[0].url, rows[1].url),
                LazyQueueItems.matchingRemoteUrls(items, -1, requested)
            )
        }
        assertEquals(1, lazy.materializedCount())
    }

    @Test
    fun movingDormantHistoryItemsKeepsSelectionAndDoesNotHydrateSharedSlots() {
        val items = seeds(67_000)
        val queue = LocalMediaPlayQueue(items, 5_000)
        val selected = requireNotNull(queue.item)
        queue.setRecovery(5_000, 1234)

        queue.move(0, 66_000)
        assertEquals(4_999, queue.index)
        assertSame(selected, queue.item)
        assertEquals(1, items.materializedCount())

        queue.move(66_000, 0)
        assertEquals(5_000, queue.index)
        assertSame(selected, queue.item)
        assertEquals(1234L, selected.recoveryPosition)
        assertEquals(1, items.materializedCount())
        assertEquals("https://fixture.example/0", queue.getItem(0)?.url)
        assertEquals(67_000, queue.size())
    }

    @Test
    fun removingDormantHistoryItemsPreservesSelectionAndDurationCache() {
        val items = seeds(67_000)
        val queue = LocalMediaPlayQueue(items, 5_000)
        val selected = requireNotNull(queue.item)
        queue.setRecovery(5_000, 1234)
        assertEquals(QueueDurationTotals(600_000, 8_040_000), LazyQueueItems.durationTotals(queue.streams, queue.index))

        queue.remove(0)
        queue.remove(queue.size() - 1)

        assertEquals(66_998, queue.size())
        assertEquals(4_999, queue.index)
        assertSame(selected, queue.item)
        assertEquals(1234L, selected.recoveryPosition)
        assertEquals(1, items.materializedCount())
        assertEquals(QueueDurationTotals(599_880, 8_039_760), LazyQueueItems.durationTotals(queue.streams, queue.index))
        assertEquals(1, items.materializedCount())
    }

    @Test
    fun removingDormantShuffledItemDoesNotResurrectItAfterUnshuffle() {
        val items = seeds(1_000)
        val queue = LocalMediaPlayQueue(items, 500)
        val selected = requireNotNull(queue.item)
        val urls = (0 until 1_000).map { "https://fixture.example/$it" }.toSet()
        queue.shuffle()

        queue.remove(1)

        assertEquals(999, queue.size())
        assertSame(selected, queue.item)
        assertEquals(1, items.materializedCount())
        val remaining = LazyQueueItems.matchingRemoteUrls(queue.streams, 0, urls)
        assertEquals(999, remaining.size)
        queue.unshuffle()
        assertEquals(999, queue.size())
        assertSame(selected, queue.item)
        assertEquals(remaining, LazyQueueItems.matchingRemoteUrls(queue.streams, 0, urls))
        assertEquals(1, items.materializedCount())
        assertEquals(urls.filter { it in remaining }, queue.streams.map { it.url })
    }

    @Test
    fun removingMaterializedShuffledItemStillRemovesItFromBothOrders() {
        val queue = LocalMediaPlayQueue(seeds(20), 10)
        val selected = requireNotNull(queue.item)
        queue.shuffle()
        val removed = requireNotNull(queue.getItem(1))
        queue.remove(1)
        queue.unshuffle()
        assertSame(selected, queue.item)
        assertEquals(19, queue.size())
        assertFalse(queue.streams.contains(removed))
    }

    @Test
    fun movingMaterializedAutoQueuedItemMarksItManualAcrossSharedOrders() {
        val items = seeds(3)
        val copy = items.copyForQueue()
        val selected = items[1]
        selected.setAutoQueued(true)
        LazyQueueItems.moveQueueItem(copy, 1, 2)
        assertSame(selected, copy[2])
        assertSame(selected, items[1])
        assertFalse(selected.isAutoQueued)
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

    @Test
    fun restoredDiskQueueKeepsLaterHistoryAppendsLazy() {
        for (shuffled in listOf(false, true)) {
            val queue = LocalMediaPlayQueue(seeds(3), 1)
            queue.setRecovery(1, 4321)
            if (shuffled) queue.shuffle()
            val bytes = ByteArrayOutputStream().also { output ->
                ObjectOutputStream(output).use { LazyQueueItems.writeForStateCache(it, queue) }
            }.toByteArray()
            val restored = ObjectInputStream(ByteArrayInputStream(bytes)).use {
                it.readObject() as LocalMediaPlayQueue
            }
            val selected = requireNotNull(restored.item)
            val view = restored.streams
            val incoming = seeds(10_000)
            val source = LocalMediaPlayQueue(incoming, 5_000)
            source.setRecovery(5_000, 1234)

            restored.append(source.streams)

            assertEquals(10_003, view.size)
            assertSame(selected, restored.item)
            assertEquals(4321L, selected.recoveryPosition)
            assertEquals(1, incoming.materializedCount())
            if (shuffled) restored.unshuffle()
            assertEquals(1, restored.index)
            assertSame(selected, restored.item)
            assertSame(source.item, restored.getItem(5_003))
            assertEquals(1234L, restored.getItem(5_003)?.recoveryPosition)
            assertEquals(1, incoming.materializedCount())
        }
    }

    @Test
    fun compactQueueRestoreKeepsSharedDormantSlotsAcrossShuffleOrders() {
        val queue = LocalMediaPlayQueue(seeds(10_000), 5_000)
        queue.shuffle()
        val bytes = ByteArrayOutputStream().also { output ->
            ObjectOutputStream(output).use { LazyQueueItems.writeForMemoryCache(it, queue) }
        }.toByteArray()
        val restored = ObjectInputStream(ByteArrayInputStream(bytes)).use {
            it.readObject() as LocalMediaPlayQueue
        }
        val selected = requireNotNull(restored.item)
        val another = requireNotNull(restored.getItem(1))
        restored.unshuffle()
        assertSame(selected, restored.item)
        assertEquals(5_000, restored.index)
        assertSame(another, restored.getItem(restored.indexOf(another)))
    }

    @Test
    fun publicQueueViewAndLocalMediaCheckDoNotHydrateDormantItems() {
        val items = seeds(10_000)
        val queue = LocalMediaPlayQueue(items, 5_000)
        val selected = requireNotNull(queue.item)
        assertFalse(queue.containsLocalMedia())
        assertEquals(5_000, queue.streams.indexOf(selected))
        assertTrue(queue.streams.contains(selected))
        assertEquals(1, items.materializedCount())

        val local = StreamEntity(serviceId = 0, url = "content://media/1", title = "Local", streamType = StreamType.AUDIO_STREAM, duration = 120, uploader = "Artist", sourceType = StreamEntity.SOURCE_TYPE_LOCAL)
        val mixed = LazyQueueItems.fromSeeds(
            listOf(
                QueueItemSeed.from(StreamEntity(serviceId = 0, url = "https://fixture.example/remote", title = "Remote", streamType = StreamType.VIDEO_STREAM, duration = 120, uploader = "Channel")),
                QueueItemSeed.from(local)
            )
        )
        val mixedQueue = LocalMediaPlayQueue(mixed, 0)
        assertTrue(mixedQueue.containsLocalMedia())
        assertEquals(1, mixed.materializedCount())
    }

    @Test
    fun rebuildingQueueFromPublicViewKeepsDormantItemsAndIndependentOrdering() {
        val items = seeds(67_000)
        val original = LocalMediaPlayQueue(items, 5_000)
        original.setRecovery(5_000, 1234)
        val rebuilt = LocalMediaPlayQueue(original.streams, 7_000)

        assertEquals(67_000, rebuilt.size())
        assertTrue(original.equalStreams(rebuilt))
        assertEquals(2, items.materializedCount())
        assertSame(original.item, rebuilt.getItem(5_000))
        assertEquals(1234L, rebuilt.getItem(5_000)?.recoveryPosition)
        assertSame(original.getItem(7_000), rebuilt.item)

        rebuilt.move(7_000, 7_001)
        assertEquals(7_001, rebuilt.index)
        assertSame(rebuilt.item, original.getItem(7_000))
        assertEquals(5_000, original.index)
        assertEquals(2, items.materializedCount())
        assertFalse(original.equalStreams(rebuilt))
        assertEquals(2, items.materializedCount())
    }

    @Test
    fun appendingLargeLazyPublicViewToShuffledLazyQueuePreservesSlotsAndOriginalOrder() {
        val items = seeds(67_000)
        val source = LocalMediaPlayQueue(items, 5_000)
        source.setRecovery(5_000, 1234)
        val destinationItems = seeds(3)
        val destination = LocalMediaPlayQueue(destinationItems, 1)
        val selected = requireNotNull(destination.item)
        destination.shuffle()

        destination.append(source.streams)
        assertEquals(67_003, destination.size())
        assertSame(selected, destination.item)
        assertEquals(1, items.materializedCount())
        assertEquals(1, destinationItems.materializedCount())

        destination.unshuffle()
        assertEquals(1, destination.index)
        assertSame(selected, destination.item)
        assertSame(source.item, destination.getItem(5_003))
        assertEquals(1234L, destination.getItem(5_003)?.recoveryPosition)
        assertEquals(67_000, source.size())
        assertEquals(1, items.materializedCount())
    }

    @Test
    fun appendingLazyHistoryToInitiallyEagerQueueKeepsExistingPublicViewLive() {
        val initial = seeds(3).toList()
        val destination = LocalMediaPlayQueue(initial, 1)
        val view = destination.streams
        val incoming = seeds(67_000)
        val source = LocalMediaPlayQueue(incoming, 5_000)
        source.setRecovery(5_000, 1234)

        destination.append(source.streams)

        assertEquals(67_003, destination.size())
        assertEquals(67_003, view.size)
        assertSame(initial[1], destination.item)
        assertSame(initial[0], view[0])
        assertSame(source.item, view[5_003])
        assertEquals(1234L, view[5_003].recoveryPosition)
        assertEquals(5_003, view.indexOf(requireNotNull(source.item)))
        assertEquals(1, incoming.materializedCount())
    }

    @Test
    fun appendingLazyHistoryToShuffledInitiallyEagerQueueKeepsSharedSlots() {
        val initial = seeds(3).toList()
        val destination = LocalMediaPlayQueue(initial, 1)
        val view = destination.streams
        destination.shuffle()
        val incoming = seeds(10_000)
        val source = LocalMediaPlayQueue(incoming, 5_000)
        source.setRecovery(5_000, 1234)

        destination.append(source.streams)
        assertEquals(10_003, view.size)
        assertSame(initial[1], destination.item)
        assertEquals(1, incoming.materializedCount())
        destination.unshuffle()

        assertEquals(1, destination.index)
        assertSame(initial[1], destination.item)
        assertSame(source.item, destination.getItem(5_003))
        assertEquals(1234L, destination.getItem(5_003)?.recoveryPosition)
        assertEquals(1, incoming.materializedCount())
    }

    @Test
    fun enqueueNextSkipsAnEquivalentDormantItemWithoutHydratingIt() {
        val items = seeds(67_000)
        val queue = LocalMediaPlayQueue(items, 5_000)
        val selected = requireNotNull(queue.item)
        val equivalent = seeds(5_002)[5_001]

        queue.enqueueNext(equivalent, true)

        assertEquals(67_000, queue.size())
        assertEquals(5_000, queue.index)
        assertSame(selected, queue.item)
        assertEquals(1, items.materializedCount())
    }

    @Test
    fun enqueueNextInsertsDifferentItemWithoutHydratingTheFormerNextSlot() {
        val items = seeds(10_000)
        val queue = LocalMediaPlayQueue(items, 5_000)
        val selected = requireNotNull(queue.item)
        val incoming = seeds(1)[0]

        queue.enqueueNext(incoming, true)

        assertEquals(10_001, queue.size())
        assertEquals(5_000, queue.index)
        assertSame(selected, queue.item)
        assertSame(incoming, queue.getItem(5_001))
        assertEquals(1, items.materializedCount())
        assertEquals("https://fixture.example/5001", queue.getItem(5_002)?.url)
    }

    @Test
    fun manualLazyAppendReplacesAutoQueuedTailWithoutHydratingIncomingItems() {
        val items = seeds(10_000)
        val source = LocalMediaPlayQueue(items, 5_000)
        val destination = LocalMediaPlayQueue(seeds(3), 0)
        val tail = requireNotNull(destination.getItem(2))
        tail.setAutoQueued(true)
        destination.append(source.streams)

        assertEquals(10_002, destination.size())
        assertFalse(destination.streams.contains(tail))
        assertSame(source.item, destination.getItem(5_002))
        assertEquals(1, items.materializedCount())
    }

    @Test
    fun diskStateGraphPreservesSharedItemsWithoutHydratingTheLiveQueue() {
        val items = seeds(10_000)
        val queue = LocalMediaPlayQueue(items, 5_000)
        queue.setRecovery(5_000, 1234)
        queue.shuffle()
        val view = queue.streams
        val bytes = ByteArrayOutputStream().also { output ->
            ObjectOutputStream(output).use {
                LazyQueueItems.writeForStateCache(it, arrayListOf(queue, view))
            }
        }.toByteArray()
        assertEquals(1, items.materializedCount())

        val restored = ObjectInputStream(ByteArrayInputStream(bytes)).use {
            it.readObject() as List<*>
        }
        val restoredQueue = restored[0] as LocalMediaPlayQueue
        val restoredView = restored[1] as List<*>
        assertEquals(10_000, restoredQueue.size())
        assertSame(restoredQueue.item, restoredView[0])
        assertEquals(1234L, restoredQueue.item?.recoveryPosition)
        val dormant = requireNotNull(restoredQueue.getItem(1))
        assertSame(dormant, restoredView[1])
        restoredQueue.unshuffle()
        assertEquals(5_000, restoredQueue.index)
        assertSame(restoredView[0], restoredQueue.item)
        assertSame(dormant, restoredQueue.getItem(restoredQueue.indexOf(dormant)))
        assertEquals((0 until 10_000).map { "https://fixture.example/$it" }, restoredQueue.streams.map { it.url })
        assertEquals(1, items.materializedCount())
    }

    @Test
    fun failedDiskStateWriteDoesNotLeakSnapshotScope() {
        val items = seeds(20)
        val queue = LocalMediaPlayQueue(items, 5)
        val failure = runCatching {
            ObjectOutputStream(ByteArrayOutputStream()).use {
                LazyQueueItems.writeForStateCache(it, arrayListOf(queue, Any()))
            }
        }
        assertTrue(failure.exceptionOrNull() is java.io.NotSerializableException)
        assertEquals(1, items.materializedCount())

        ObjectOutputStream(ByteArrayOutputStream()).use { it.writeObject(queue) }
        assertEquals(20, items.materializedCount())
    }

    @Test
    fun processLocalCopyOfReadOnlyViewDoesNotMaterializeDormantItems() {
        val items = seeds(10_000)
        val queue = LocalMediaPlayQueue(items, 5_000)
        val view = queue.streams
        val serialized = ByteArrayOutputStream().also { output ->
            ObjectOutputStream(output).use {
                LazyQueueItems.writeForMemoryCache(it, view as java.io.Serializable)
            }
        }.toByteArray()
        assertEquals(1, items.materializedCount())
        val restored = ObjectInputStream(ByteArrayInputStream(serialized)).use {
            @Suppress("UNCHECKED_CAST")
            it.readObject() as List<PlayQueueItem>
        }
        assertEquals(10_000, restored.size)
        assertEquals("https://fixture.example/5000", restored[5_000].url)
        assertEquals(5_000, restored.indexOf(restored[5_000]))
        assertEquals(1, items.materializedCount())
    }

    @Test
    fun seedBuilderKeepsOrderedPagesAndTransfersOwnershipOnce() {
        val builder = LazyQueueItems.SeedBuilder(3)
        val rows = (0..2).map { index ->
            QueueItemSeed.from(StreamEntity(serviceId = 0, url = "https://fixture.example/$index", title = "Stream $index", streamType = StreamType.VIDEO_STREAM, duration = 120, uploader = "Channel"))
        }
        builder.addPage(rows.take(2))
        builder.addPage(rows.drop(2))
        val items = builder.build()
        assertEquals(0, items.materializedCount())
        assertEquals(3, items.size)
        assertEquals("https://fixture.example/2", items[2].url)
        assertEquals(1, items.materializedCount())
        assertTrue(runCatching { builder.build() }.isFailure)
        assertTrue(runCatching { builder.addPage(rows) }.isFailure)
    }

    @Test
    fun emptyQueueCanResetSelectionAfterAnError() {
        val queue = LocalMediaPlayQueue(emptyList(), 0)
        queue.error()
        assertEquals(1, queue.index)
        queue.index = 0
        assertEquals(0, queue.index)
        assertTrue(queue.isEmpty)
        assertEquals(null, queue.item)
        assertFalse(queue.previous())
    }

    @Test
    fun exhaustedQueueDoesNotInsertNullWhenShuffled() {
        val items = seeds(3)
        val queue = LocalMediaPlayQueue(items, 2)
        queue.error()
        assertEquals(3, queue.index)
        assertEquals(null, queue.item)
        queue.shuffle()
        assertFalse(queue.isShuffled)
        assertEquals(3, queue.size())
        assertEquals(3, queue.index)
        assertEquals(1, items.materializedCount())
        assertEquals((0 until 3).map { "https://fixture.example/$it" }, queue.streams.map { it.url })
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
