/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import org.schabi.newpipe.player.playqueue.PlayQueue

/**
 * Seed the selected window and explicit resume position before Media3 can publish its first
 * timeline. Let the existing queue synchronizer consume recovery after the source is attached.
 */
internal fun prepareQueueMediaSource(engine: ExoPlayer, source: MediaSource, queue: PlayQueue?) {
    val position = queue?.item?.recoveryPosition
    if (queue != null && queue.index in 0 until queue.size() &&
        (queue.learningPlaylistContext != null || position != null && position >= 0)
    ) {
        // A lesson selection is explicit even when it has no saved timestamp.
        engine.setMediaSources(listOf(source), queue.index, position?.takeIf { it >= 0 } ?: C.TIME_UNSET)
    } else {
        engine.setMediaSource(source, false)
    }
    engine.prepare()
}
