/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView

/** Freeze row order, sharing the lazy slots and their playback identity with the queue. */
internal class QueueRows private constructor(private val order: LazyQueueItems, val selected: Int) {
    val items = order.readOnlyView()

    fun dispatchFrom(old: QueueRows, adapter: RecyclerView.Adapter<*>) {
        // Several queued events may describe a single visible transition. A tail replacement
        // also arrives as an append, so derive all notifications from the actual rows.
        if (maxOf(order.size, old.order.size) > 1000) {
            // Bound the cost of diffing a large shuffle on the UI thread.
            if (order.size != old.order.size || order.indices.any { !order.sameSlot(it, old.order, it) }) {
                adapter.notifyDataSetChanged()
            } else if (selected != old.selected) {
                if (old.selected in order.indices) adapter.notifyItemChanged(old.selected)
                if (selected in order.indices) adapter.notifyItemChanged(selected)
            }
            return
        }
        DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = old.order.size
            override fun getNewListSize() = order.size
            override fun areItemsTheSame(oldIndex: Int, newIndex: Int) = order.sameSlot(newIndex, old.order, oldIndex)
            override fun areContentsTheSame(oldIndex: Int, newIndex: Int) = (oldIndex == old.selected) == (newIndex == selected)
        }).dispatchUpdatesTo(adapter)
    }

    companion object {
        @JvmStatic
        fun capture(queue: PlayQueue): QueueRows = synchronized(queue) {
            QueueRows(LazyQueueItems.copyPlaybackQueueItems(queue.streams) as LazyQueueItems, queue.index)
        }
    }
}
