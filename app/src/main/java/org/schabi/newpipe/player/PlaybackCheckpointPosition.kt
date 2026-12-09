/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import androidx.media3.exoplayer.ExoPlayer
import org.schabi.newpipe.player.playqueue.PlayQueue

/** Never replace a captured resume timestamp using an empty, provisional or mismatched window. */
internal object PlaybackCheckpointPosition {
    fun read(player: Player, queue: PlayQueue, engine: ExoPlayer): Long? {
        val item = queue.item ?: return null
        if (player.playQueue !== queue) return null
        val window = LivePlaybackWindow.matching(player, engine, item) ?: return null
        if (window.isPlaceholder) return null
        val position = engine.contentPosition.takeIf { it >= 0 } ?: return null
        val duration = window.durationMs
        return if (duration >= 0) position.coerceAtMost(duration) else position
    }
}
