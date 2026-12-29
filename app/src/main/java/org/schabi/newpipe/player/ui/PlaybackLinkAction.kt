// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.ui

import android.view.View
import org.schabi.newpipe.player.CurrentPlaybackShare
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.util.external_communication.ShareUtils

internal object PlaybackLinkAction {
    private fun timestamp(player: Player) = player.currentItem?.let { CurrentPlaybackShare.timestampedUrlForItem(player, it) }

    @JvmStatic
    fun update(player: Player, button: View) {
        button.visibility = if (timestamp(player) != null) View.VISIBLE else View.GONE
    }

    @JvmStatic
    fun copy(player: Player) {
        timestamp(player)?.let { ShareUtils.copyToClipboard(player.context, it) }
    }

    @JvmStatic
    fun copyCurrent(player: Player): Boolean {
        if (player.currentItem == null) return false
        ShareUtils.copyToClipboard(player.context, player.videoUrlAtCurrentTime)
        return true
    }
}
