/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueueItem

/** A live seek or checkpoint belongs to one synchronized queue occurrence and engine window. */
internal object LivePlaybackWindow {
    fun matching(player: Player, engine: ExoPlayer, item: PlayQueueItem): Timeline.Window? {
        val queue = player.playQueue ?: return null
        val index = engine.currentMediaItemIndex
        // Queue synchronization can apply the next item's profile before Media3 changes windows.
        // Even two occurrences of the same URL must not complete each other's catch-up.
        if (queue.item !== item || player.currentItem !== item || queue.index != index) return null
        val tag = MediaItemTag.from(engine.currentMediaItem).orElse(null) ?: return null
        if (!matches(tag, item)) return null
        val timeline = engine.currentTimeline
        if (timeline.isEmpty || index !in 0 until timeline.windowCount) return null
        return timeline.getWindow(index, Timeline.Window())
    }

    private fun matches(tag: MediaItemTag, item: PlayQueueItem): Boolean {
        if (tag.serviceId != item.serviceId || item.url.isBlank()) return false
        if (tag.streamUrl == item.url) return true
        // Extractors can canonicalize the request URL. Only accept the original URL
        // explicitly carried by this tag's own metadata, not an inferred URL alias.
        val info = tag.maybeStreamInfo.orElse(null) ?: return false
        return info.serviceId == item.serviceId && info.url == tag.streamUrl &&
            info.originalUrl == item.url
    }
}
