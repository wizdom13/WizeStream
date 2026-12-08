/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasource

import androidx.media3.exoplayer.source.MediaSource
import java.util.Collections

/** Batch placeholder insertion to avoid one source-list update per queue entry. */
object SourcePlaceholderBatch {
    @JvmStatic
    fun expandToSize(playlist: ManagedMediaSourcePlaylist, targetSize: Int) {
        synchronized(playlist) {
            val missing = targetSize - playlist.size()
            if (missing <= 0) return
            playlist.parentMediaSource.addMediaSources(
                Collections.nCopies<MediaSource>(missing, PlaceholderMediaSource.COPY)
            )
        }
    }
}
