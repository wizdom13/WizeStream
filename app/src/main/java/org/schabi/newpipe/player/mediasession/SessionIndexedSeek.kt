/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasession

import org.schabi.newpipe.player.Player

/** An indexed session scrub must not seek the outgoing item's timeline during a queue switch. */
internal object SessionIndexedSeek {
    @JvmStatic
    fun handle(player: Player, index: Int, positionMs: Long): Boolean {
        val queue = player.playQueue ?: return false
        if (index !in 0 until queue.size()) return false
        val item = queue.getItem(index) ?: return false
        val engine = player.getExoPlayer() ?: return true
        if (positionMs >= 0) {
            if (queue.index == index && engine.currentMediaItemIndex == index && player.currentItem === item) {
                player.seekTo(positionMs)
                return true
            }
            // The queue synchronizer consumes this position on the selected occurrence.
            queue.setRecovery(index, positionMs)
        }
        player.selectQueueItem(item)
        return true
    }
}
