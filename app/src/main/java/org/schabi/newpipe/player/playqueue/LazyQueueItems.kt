/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import java.io.Serializable
import java.util.Collections
import java.util.RandomAccess

/**
 * Owns a complete ordered metadata snapshot, without creating all PlayQueueItems at once.
 * The mutable lists for shuffle and unshuffle share slots, so an item's identity and
 * mutable playback state survive either order. No slot performs database or network I/O.
 */
class LazyQueueItems private constructor(private val slots: ArrayList<Slot>) : AbstractMutableList<PlayQueueItem>(), RandomAccess, Serializable {
    private class Slot(private var seed: QueueItemSeed?, private var item: PlayQueueItem?) {
        @Synchronized
        fun get(): PlayQueueItem {
            item?.let { return it }
            val value = checkNotNull(seed).materialize()
            item = value
            seed = null
            return value
        }

        @Synchronized
        fun holds(value: PlayQueueItem): Boolean = item === value

        @Synchronized
        fun isMaterialized(): Boolean = item != null
    }

    override val size: Int get() = slots.size

    override fun get(index: Int): PlayQueueItem = slots[index].get()

    override fun set(index: Int, element: PlayQueueItem): PlayQueueItem = slots.set(index, Slot(null, element)).get()

    override fun add(index: Int, element: PlayQueueItem) {
        slots.add(index, Slot(null, element))
        modCount++
    }

    override fun removeAt(index: Int): PlayQueueItem {
        val removed = slots.removeAt(index)
        modCount++
        return removed.get()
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

    fun copyForQueue(): LazyQueueItems = LazyQueueItems(ArrayList(slots))

    fun shuffleSlots() {
        Collections.shuffle(slots)
    }

    internal fun materializedCount(): Int = slots.count { it.isMaterialized() }

    /** Keep the existing serialized ArrayList of PlayQueueItem objects on the wire. */
    @Suppress("unused")
    private fun writeReplace(): Any = ArrayList(this)

    companion object {
        internal fun fromSeeds(seeds: List<QueueItemSeed>): LazyQueueItems = LazyQueueItems(
            ArrayList<Slot>(seeds.size).apply { seeds.forEach { add(Slot(it, null)) } }
        )
    }
}
