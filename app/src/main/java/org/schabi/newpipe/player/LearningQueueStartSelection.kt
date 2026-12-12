/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem

/** The explicit logical lesson owns startup until Media3 confirms the selected source. */
internal class LearningQueueStartSelection {
    private var pending: PlayQueue? = null
    private var idlePreparationArmed = false

    // Keep only the most recent retirement reason for the bounded playback test diagnostics.
    var lastRetirement: String? = null
        private set

    val isPending: Boolean
        get() = pending != null

    fun begin(queue: PlayQueue?) {
        val next = queue?.takeIf { it.learningPlaylistContext != null && it.item != null }
        if (next != null) {
            lastRetirement = null
        } else if (pending != null) {
            lastRetirement = "begin without a selected lesson"
        }
        pending = next
        idlePreparationArmed = false
    }

    fun clear(reason: String = "cleared") {
        if (pending != null) lastRetirement = reason
        pending = null
        idlePreparationArmed = false
    }

    /** Arm one recovery only after a source was attached or a lesson explicitly selected. */
    fun armIdlePreparation(queue: PlayQueue?) {
        idlePreparationArmed = queue != null && pending === queue
    }

    fun cancelIdlePreparation() {
        idlePreparationArmed = false
    }

    /** An idle engine is not evidence that the selected lesson was prepared. Retry once only
     * when the same logical queue and exact source have settled, without changing play/pause. */
    fun takeIdlePreparation(
        queue: PlayQueue?,
        index: Int,
        synchronizedItem: PlayQueueItem?,
        idleWithoutError: Boolean,
        matchesSource: (PlayQueueItem) -> Boolean
    ): Boolean {
        val starting = pending ?: return false
        if (!idlePreparationArmed || !idleWithoutError || starting !== queue) return false
        val selected = starting.item ?: return false
        if (index != starting.index || synchronizedItem !== selected || !matchesSource(selected)) return false
        idlePreparationArmed = false
        return true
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
            clear("queue replaced")
            return true
        }
        // A genuine user queue selection or removal changes the logical selection first.
        // Do not pin the numeric index or item from the original attachment.
        val selected = starting.item ?: run {
            clear("selected item removed")
            return true
        }
        if (index != starting.index || synchronizedItem !== selected || !matchesSource(selected)) return false
        if (ready) clear("selected engine ready")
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
