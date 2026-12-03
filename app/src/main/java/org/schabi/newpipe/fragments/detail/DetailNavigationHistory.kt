/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import androidx.annotation.MainThread
import java.util.IdentityHashMap
import java.util.LinkedList
import org.schabi.newpipe.player.playqueue.PlayQueue

/**
 * Recent Details navigation, retaining the original queues for Back and service reattachment.
 *
 * The displayed queue and one entry for the active player are exempt from the item budget: a
 * large currently selected playlist must remain complete and playable. Once retired, that queue
 * is subject to the same budget as other history. Eviction only drops references; it never
 * disposes or edits a queue that another screen or the player may still own.
 */
@MainThread
internal class DetailNavigationHistory @JvmOverloads constructor(
    private val maxEntries: Int = MAX_ENTRIES,
    private val maxInactiveItems: Int = MAX_INACTIVE_ITEMS
) {
    private val entries = LinkedList<StackItem>()

    init {
        require(maxEntries >= 2)
        require(maxInactiveItems >= 0)
    }

    fun isEmpty(): Boolean = entries.isEmpty()

    fun size(): Int = entries.size

    fun peek(): StackItem? = entries.peek()

    fun push(item: StackItem, activeQueue: PlayQueue?) {
        if (entries.peek()?.playQueue?.equalStreams(item.playQueue) != true) {
            entries.push(item)
        }
        trim(activeQueue)
    }

    fun pop(activeQueue: PlayQueue?): StackItem = entries.pop().also { trim(activeQueue) }

    /** Keep live queue callbacks with their owner; recreation falls back to the newest match. */
    fun findQueue(queue: PlayQueue): StackItem? = entries.firstOrNull { it.playQueue === queue }
        ?: entries.firstOrNull { it.playQueue.equalStreams(queue) }

    fun replaceQueue(queue: PlayQueue, activeQueue: PlayQueue?) {
        findQueue(queue)?.playQueue = queue
        trim(activeQueue)
    }

    /** Recount live queue sizes after pagination, edits, or a change of active player. */
    fun trim(activeQueue: PlayQueue?) {
        val current = entries.peek() ?: return
        val active = entries.firstOrNull { it.playQueue === activeQueue }

        // A retired oversized queue should not evict every smaller recent return point first.
        entries.removeAll {
            it !== current && it !== active &&
                it.playQueue !== current.playQueue && it.playQueue !== activeQueue &&
                it.playQueue.size() > maxInactiveItems
        }

        while (entries.size > maxEntries || inactiveItems(current.playQueue, activeQueue) > maxInactiveItems) {
            val oldest = entries.descendingIterator()
            var removed = false
            while (oldest.hasNext()) {
                val candidate = oldest.next()
                if (candidate !== current && candidate !== active) {
                    oldest.remove()
                    removed = true
                    break
                }
            }
            if (!removed) break
        }
    }

    private fun inactiveItems(currentQueue: PlayQueue, activeQueue: PlayQueue?): Long {
        val counted = IdentityHashMap<PlayQueue, Boolean>()
        var total = 0L
        for (entry in entries) {
            val queue = entry.playQueue
            if (queue !== currentQueue && queue !== activeQueue && counted.put(queue, true) == null) {
                total += queue.size().toLong()
            }
        }
        return total
    }

    fun clear() = entries.clear()

    companion object {
        // Keep useful recent Back navigation without retaining every playlist visited in a session.
        internal const val MAX_ENTRIES = 20
        internal const val MAX_INACTIVE_ITEMS = 2_000
    }
}
