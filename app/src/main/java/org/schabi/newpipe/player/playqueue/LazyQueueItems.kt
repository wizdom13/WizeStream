/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import java.io.ObjectOutputStream
import java.io.Serializable
import java.util.Collections
import java.util.IdentityHashMap
import java.util.RandomAccess

/**
 * Owns a complete ordered metadata snapshot, without creating all PlayQueueItems at once.
 * The mutable lists for shuffle and unshuffle share slots, so an item's identity and
 * mutable playback state survive either order. No slot performs database or network I/O.
 */
class LazyQueueItems private constructor(private val slots: ArrayList<Slot>) : AbstractMutableList<PlayQueueItem>(), RandomAccess, Serializable {
    private class Slot(private var seed: QueueItemSeed?, private var item: PlayQueueItem?) : Serializable {
        @Suppress("unused")
        @Synchronized
        private fun writeObject(output: ObjectOutputStream) {
            // Do not serialize a half-materialized slot if another thread reads it.
            output.defaultWriteObject()
        }

        @Synchronized
        fun get(): PlayQueueItem {
            item?.let { return it }
            val value = checkNotNull(seed).materialize()
            item = value
            seed = null
            return value
        }

        @Synchronized
        fun bind(): RowBinding = RowBinding(item ?: checkNotNull(seed).materialize(), ::get)

        /** Preserve graph identity without permanently hydrating a dormant slot. */
        @Synchronized
        fun snapshot(snapshots: IdentityHashMap<Slot, PlayQueueItem>): PlayQueueItem {
            snapshots[this]?.let { return it }
            item?.let { return it }
            return checkNotNull(seed).materialize().also { snapshots[this] = it }
        }

        @Synchronized
        fun identity(): QueueStreamIdentity = item?.let { QueueStreamIdentity.from(it) }
            ?: checkNotNull(seed).identity()

        @Synchronized
        fun remoteUrlForService(serviceId: Int): String? {
            val current = item
            return if (current != null) {
                remoteItemUrl(current, serviceId)
            } else {
                checkNotNull(seed).remoteUrlForService(serviceId)
            }
        }

        @Synchronized
        fun holds(value: PlayQueueItem): Boolean = item === value

        @Synchronized
        fun isMaterialized(): Boolean = item != null

        @Synchronized
        fun isLocalMedia(): Boolean = item?.isLocalMedia ?: checkNotNull(seed).isLocalMedia()

        @Synchronized
        fun durationSeconds(): Long = item?.duration ?: checkNotNull(seed).durationSeconds()

        // Database seeds construct ordinary, never automatically queued items.
        @Synchronized
        fun isAutoQueued(): Boolean = item?.isAutoQueued ?: false

        @Synchronized
        fun markManual() {
            // Dormant database seeds are already manual; do not hydrate them.
            item?.setAutoQueued(false)
        }
    }

    /** Scrolling only needs a preview. Resolve the original slot on interaction, even after a move. */
    class RowBinding internal constructor(val preview: PlayQueueItem, private val resolve: () -> PlayQueueItem) {
        fun selectedItem(): PlayQueueItem = resolve()
    }

    // Remote durations are immutable; local metadata can change on shared slots.
    // Keep this derived index process-local and rebuild only after ordering changes.
    @Transient
    private var durationPrefix: LongArray? = null

    @Transient
    private var hasMutableDurations = false

    private fun invalidateDurationPrefix() {
        durationPrefix = null
        hasMutableDurations = false
    }

    private fun cachedDurationTotals(index: Int): QueueDurationTotals? {
        if (hasMutableDurations) return null
        val prefix = durationPrefix ?: run {
            if (slots.any { it.isLocalMedia() }) {
                hasMutableDurations = true
                return null
            }
            LongArray(size + 1).also { sums ->
                for (position in slots.indices) {
                    sums[position + 1] = sums[position] + slots[position].durationSeconds()
                }
                durationPrefix = sums
            }
        }
        return QueueDurationTotals(prefix[index], prefix[size])
    }

    override val size: Int get() = slots.size

    override fun get(index: Int): PlayQueueItem = slots[index].get()

    override fun set(index: Int, element: PlayQueueItem): PlayQueueItem {
        val previous = slots.set(index, Slot(null, element))
        invalidateDurationPrefix()
        return previous.get()
    }

    override fun add(index: Int, element: PlayQueueItem) {
        slots.add(index, Slot(null, element))
        invalidateDurationPrefix()
        modCount++
    }

    override fun removeAt(index: Int): PlayQueueItem = removeSlotAt(index).get()

    private fun removeSlotAt(index: Int): Slot {
        val removed = slots.removeAt(index)
        invalidateDurationPrefix()
        modCount++
        return removed
    }

    // PlayQueueItem equality is identity. Looking for an existing object must not
    // instantiate every earlier slot merely to determine its current position.
    override fun indexOf(element: PlayQueueItem): Int = slots.indexOfFirst { it.holds(element) }

    override fun lastIndexOf(element: PlayQueueItem): Int = slots.indexOfLast { it.holds(element) }

    override fun contains(element: PlayQueueItem): Boolean = indexOf(element) >= 0

    override fun remove(element: PlayQueueItem): Boolean {
        val index = indexOf(element)
        if (index < 0) return false
        removeAt(index)
        return true
    }

    /** Compare ordered stream identities without instantiating dormant queue items. */
    fun sameStreams(other: List<PlayQueueItem>): Boolean {
        if (size != other.size) return false
        val otherLazy = lazyItems(other)
        if (otherLazy === this) return true
        for (index in slots.indices) {
            val slot = slots[index]
            if (otherLazy != null) {
                val candidate = otherLazy.slots[index]
                if (slot !== candidate && slot.identity() != candidate.identity()) return false
            } else if (slot.identity() != QueueStreamIdentity.from(other[index])) {
                return false
            }
        }
        return true
    }

    /** Preserve lazy identity lookups through the public immutable queue view. */
    fun readOnlyView(): List<PlayQueueItem> = ReadOnly(this)

    private class ReadOnly(val items: LazyQueueItems) : AbstractList<PlayQueueItem>(), RandomAccess, Serializable {
        override val size: Int get() = items.size
        override fun get(index: Int): PlayQueueItem = items[index]
        override fun contains(element: PlayQueueItem): Boolean = items.contains(element)
        override fun indexOf(element: PlayQueueItem): Int = items.indexOf(element)
        override fun lastIndexOf(element: PlayQueueItem): Int = items.lastIndexOf(element)

        @Suppress("unused")
        private fun writeReplace(): Any = if (compactCacheCopy.get() == true) this else Collections.unmodifiableList(items.persistentItems())
    }

    internal fun sameSlot(index: Int, other: LazyQueueItems, otherIndex: Int): Boolean = slots[index] === other.slots[otherIndex]

    fun copyForQueue(): LazyQueueItems = LazyQueueItems(ArrayList(slots))

    private fun appendSlots(other: LazyQueueItems) {
        if (slots.addAll(other.slots)) {
            invalidateDurationPrefix()
            modCount++
        }
    }

    private fun moveSlot(source: Int, target: Int) {
        val slot = slots.removeAt(source)
        slot.markManual()
        slots.add(target, slot)
        invalidateDurationPrefix()
        modCount++
    }

    fun shuffleSlots() {
        Collections.shuffle(slots)
        invalidateDurationPrefix()
    }

    internal fun materializedCount(): Int = slots.count { it.isMaterialized() }

    private fun persistentItems(): ArrayList<PlayQueueItem> {
        val snapshots = stateCacheSnapshots.get() ?: return ArrayList(this)
        return ArrayList<PlayQueueItem>(size).apply { slots.forEach { add(it.snapshot(snapshots)) } }
    }

    /** Persistent serialization retains the existing ArrayList wire format. */
    @Suppress("unused")
    private fun writeReplace(): Any = if (compactCacheCopy.get() == true) this else persistentItems()

    /** Accumulates bounded pages directly into the final slots, without a second full seed list. */
    internal class SeedBuilder(expectedSize: Int) {
        private var slots: ArrayList<Slot>? = ArrayList(expectedSize)
        private val window = if (expectedSize >= 1_000) HistoryMetadataWindow() else null

        fun addPage(seeds: List<QueueItemSeed>) {
            val target = checkNotNull(slots)
            if (window == null) {
                seeds.forEach { target.add(Slot(it, null)) }
            } else {
                window.pack(seeds) { target.add(Slot(it, null)) }
            }
        }

        fun build(): LazyQueueItems {
            val result = LazyQueueItems(checkNotNull(slots))
            slots = null
            return result
        }
    }

    companion object {
        private val compactCacheCopy = ThreadLocal<Boolean>()
        private val stateCacheSnapshots = ThreadLocal<IdentityHashMap<Slot, PlayQueueItem>>()

        /** Copy queue ordering without materializing an existing lazy public view. */
        @JvmStatic
        fun copyQueueItems(items: List<PlayQueueItem>): MutableList<PlayQueueItem> = when (items) {
            is ReadOnly -> items.items.copyForQueue()
            is LazyQueueItems -> items.copyForQueue()
            else -> ArrayList(items)
        }

        /**
         * Start new queues with stable slot-backed storage even when their initial items are
         * already materialized. A later lazy append can then retain dormant slots without
         * replacing the backing list of a previously returned public view.
         */
        @JvmStatic
        fun copyPlaybackQueueItems(items: List<PlayQueueItem>): MutableList<PlayQueueItem> = lazyItems(items)?.copyForQueue() ?: LazyQueueItems(
            ArrayList<Slot>(items.size).apply { items.forEach { add(Slot(null, it)) } }
        )

        private fun lazyItems(items: List<PlayQueueItem>): LazyQueueItems? = when (items) {
            is ReadOnly -> items.items
            is LazyQueueItems -> items
            else -> null
        }

        private fun remoteItemUrl(item: PlayQueueItem, serviceId: Int): String? = if (
            item.sourceType == PlayQueueItem.SourceType.REMOTE &&
            (serviceId < 0 || item.serviceId == serviceId)
        ) {
            item.url
        } else {
            null
        }

        @JvmStatic
        fun bindRow(items: List<PlayQueueItem>, index: Int): RowBinding {
            lazyItems(items)?.let { return it.slots[index].bind() }
            val item = items[index]
            return RowBinding(item) { item }
        }

        /** Inspect remote URLs without hydrating slots or allocating stream identities. */
        @JvmStatic
        fun matchingRemoteUrls(items: List<PlayQueueItem>, serviceId: Int, urls: Set<String>): Set<String> {
            if (urls.isEmpty()) return emptySet()
            val result = HashSet<String>()
            fun include(url: String?) {
                if (url != null && url in urls) result.add(url)
            }
            val lazy = lazyItems(items)
            if (lazy != null) {
                for (slot in lazy.slots) {
                    include(slot.remoteUrlForService(serviceId))
                    if (result.size == urls.size) break
                }
            } else {
                for (item in items) {
                    include(remoteItemUrl(item, serviceId))
                    if (result.size == urls.size) break
                }
            }
            return result
        }

        /** Compare the next stream without materializing a dormant History slot. */
        @JvmStatic
        fun matchesStreamAt(items: List<PlayQueueItem>, index: Int, candidate: PlayQueueItem): Boolean {
            if (index !in items.indices) return false
            val lazy = lazyItems(items)
            return if (lazy != null) {
                lazy.slots[index].identity() == QueueStreamIdentity.from(candidate)
            } else {
                candidate.isSameItem(items[index])
            }
        }

        @JvmStatic
        fun containsManualItems(items: List<PlayQueueItem>): Boolean {
            return lazyItems(items)?.slots?.any { !it.isAutoQueued() } ?: items.any { !it.isAutoQueued }
        }

        @JvmStatic
        fun isAutoQueuedAt(items: List<PlayQueueItem>, index: Int): Boolean {
            return lazyItems(items)?.slots?.get(index)?.isAutoQueued() ?: items[index].isAutoQueued
        }

        @JvmStatic
        fun appendQueueItems(destination: MutableList<PlayQueueItem>, source: List<PlayQueueItem>) {
            val lazySource = lazyItems(source)
            if (destination is LazyQueueItems && lazySource != null) {
                destination.appendSlots(lazySource)
            } else {
                destination.addAll(source)
            }
        }

        /**
         * Remove a never-visited slot from both orders without creating a playback item.
         * Materialized entries retain the caller's existing object-identity/history handling.
         */
        @JvmStatic
        fun removeDormantQueueItem(
            items: MutableList<PlayQueueItem>,
            backup: MutableList<PlayQueueItem>?,
            index: Int
        ): Boolean {
            if (items !is LazyQueueItems || (backup != null && backup !is LazyQueueItems)) {
                return false
            }
            val slot = items.slots[index]
            synchronized(slot) {
                if (slot.isMaterialized()) return false
                if (backup is LazyQueueItems) {
                    val backupIndex = backup.slots.indexOf(slot)
                    if (backupIndex >= 0) backup.removeSlotAt(backupIndex)
                }
                items.removeSlotAt(index)
                return true
            }
        }

        /** A manual move preserves dormant slots and clears auto-queue status on live items. */
        @JvmStatic
        fun moveQueueItem(items: MutableList<PlayQueueItem>, source: Int, target: Int) {
            if (items is LazyQueueItems) {
                items.moveSlot(source, target)
            } else {
                val item = items.removeAt(source)
                item.setAutoQueued(false)
                items.add(target, item)
            }
        }

        @JvmStatic
        fun shuffleQueueItems(items: MutableList<PlayQueueItem>) {
            if (items is LazyQueueItems) {
                items.shuffleSlots()
            } else {
                Collections.shuffle(items)
            }
        }

        @JvmStatic
        fun containsLocalMedia(items: List<PlayQueueItem>): Boolean = when (items) {
            is ReadOnly -> items.items.slots.any { it.isLocalMedia() }
            is LazyQueueItems -> items.slots.any { it.isLocalMedia() }
            else -> items.any { it.isLocalMedia }
        }

        /** Read durations directly from slots; opening a queue header must not hydrate History. */
        @JvmStatic
        fun durationTotals(items: List<PlayQueueItem>, currentIndex: Int): QueueDurationTotals? {
            if (currentIndex !in items.indices) return null
            val lazy = lazyItems(items)
            lazy?.cachedDurationTotals(currentIndex)?.let { return it }
            val slots = lazy?.slots
            var before = 0L
            var total = 0L
            for (index in items.indices) {
                val duration = slots?.get(index)?.durationSeconds() ?: items[index].duration
                if (index < currentIndex) before += duration
                total += duration
            }
            return QueueDurationTotals(before, total)
        }

        /**
         * Write one complete disk-state graph using the legacy list format. Detached
         * items are shared across shuffled, original and public views for this write only.
         */
        @JvmStatic
        fun writeForStateCache(output: ObjectOutputStream, value: Serializable) {
            val previous = stateCacheSnapshots.get()
            stateCacheSnapshots.set(IdentityHashMap())
            try {
                output.writeObject(value)
            } finally {
                if (previous == null) stateCacheSnapshots.remove() else stateCacheSnapshots.set(previous)
            }
        }

        /** Only SerializedCache's process-local deep copy may keep unmaterialized seeds. */
        @JvmStatic
        fun writeForMemoryCache(output: ObjectOutputStream, value: Serializable) {
            val previous = compactCacheCopy.get()
            compactCacheCopy.set(true)
            try {
                output.writeObject(value)
            } finally {
                if (previous == null) compactCacheCopy.remove() else compactCacheCopy.set(previous)
            }
        }

        /** Pack every fetched History page into a shared decompression window. */
        internal fun fromPackedSeeds(seeds: List<QueueItemSeed>, window: HistoryMetadataWindow): LazyQueueItems {
            val slots = ArrayList<Slot>(seeds.size)
            window.pack(seeds) { slots.add(Slot(it, null)) }
            return LazyQueueItems(slots)
        }

        internal fun fromSeeds(seeds: List<QueueItemSeed>): LazyQueueItems = LazyQueueItems(
            ArrayList<Slot>(seeds.size).apply { seeds.forEach { add(Slot(it, null)) } }
        )
    }
}

/** Seconds, preserving existing signed duration semantics for unknown lengths. */
data class QueueDurationTotals(val beforeSeconds: Long, val totalSeconds: Long)
