/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasession

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player

/** Manual session commands supersede history restoration before reaching the transport delegate. */
class ManualSeekSessionPlayer(player: Player, private val beforeSeek: Runnable) : ForwardingPlayer(player) {
    override fun seekTo(positionMs: Long) {
        beforeSeek.run()
        super.seekTo(positionMs)
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        beforeSeek.run()
        super.seekTo(mediaItemIndex, positionMs)
    }

    override fun seekToDefaultPosition() {
        beforeSeek.run()
        super.seekToDefaultPosition()
    }

    override fun seekToDefaultPosition(mediaItemIndex: Int) {
        beforeSeek.run()
        super.seekToDefaultPosition(mediaItemIndex)
    }

    override fun seekBack() {
        beforeSeek.run()
        super.seekBack()
    }

    override fun seekForward() {
        beforeSeek.run()
        super.seekForward()
    }

    override fun seekToPreviousMediaItem() {
        beforeSeek.run()
        super.seekToPreviousMediaItem()
    }

    override fun seekToPrevious() {
        beforeSeek.run()
        super.seekToPrevious()
    }

    override fun seekToNextMediaItem() {
        beforeSeek.run()
        super.seekToNextMediaItem()
    }

    override fun seekToNext() {
        beforeSeek.run()
        super.seekToNext()
    }
}
