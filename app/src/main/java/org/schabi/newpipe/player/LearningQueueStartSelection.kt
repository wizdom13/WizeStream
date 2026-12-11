/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem

/** The explicit logical lesson owns startup until Media3 confirms the selected source. */
internal class LearningQueueStartSelection {
    private var pending: PlayQueue? = null

    val isPending: Boolean
        get() = pending != null

    fun begin(queue: PlayQueue?) {
        pending = queue?.takeIf { it.learningPlaylistContext != null && it.item != null }
    }

    fun clear() {
        pending = null
    }

    fun acceptsIndex(queue: PlayQueue, index: Int): Boolean = pending !== queue || index == queue.index

    fun acceptsEngine(
        queue: PlayQueue?,
        index: Int,
        synchronizedItem: PlayQueueItem?,
        ready: Boolean,
        matchesSource: (PlayQueueItem) -> Boolean
    ): Boolean {
        val starting = pending ?: return true
        if (starting !== queue) {
            clear()
            return true
        }
        // A genuine user queue selection or removal changes the logical selection first.
        // Do not pin the numeric index or item from the original attachment.
        val selected = starting.item ?: run {
            clear()
            return true
        }
        if (index != starting.index || synchronizedItem !== selected || !matchesSource(selected)) return false
        if (ready) clear()
        return true
    }

    companion object {
        /** A matching logical queue is not proof the engine has reached its selected lesson. */
        fun canReuse(
            requested: PlayQueue,
            active: PlayQueue,
            synchronizedItem: PlayQueueItem?,
            engineIndex: Int?
        ): Boolean {
            if (requested.learningPlaylistContext == null) return true
            val selected = active.item ?: return false
            return synchronizedItem === selected && engineIndex == active.index &&
                requested.item?.recoveryPosition == PlayQueueItem.RECOVERY_UNSET
        }
    }
}
