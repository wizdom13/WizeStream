/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.pip

import org.schabi.newpipe.player.Player
import org.schabi.newpipe.util.StreamTypeUtil

/** The presentation mode alone does not establish that the current item has video. */
internal object NativePipVideoOwner {
    @JvmStatic
    fun isEligible(player: Player?, dismissed: Boolean): Boolean {
        if (dismissed || player == null || !player.videoPlayerSelected() ||
            player.isAudioOnly || player.exoPlayerIsNull()
        ) {
            return false
        }
        val queue = player.playQueue ?: return false
        if (queue.isDisposed) return false
        val selected = queue.item ?: return false
        val current = player.currentItem ?: return false
        return selected.isSameItem(current) && StreamTypeUtil.isVideo(selected.streamType) &&
            StreamTypeUtil.isVideo(current.streamType)
    }
}
