/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import androidx.media3.common.Player as Media3Player
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.util.TimestampedUrl

/** Share a position only when the queue, resolved metadata and playback engine agree. */
object CurrentPlaybackShare {
    @JvmStatic
    fun timestampedUrlForItem(player: Player?, item: PlayQueueItem): String? {
        if (player?.currentItem !== item) return null
        return timestampedUrl(player, item.url, item.serviceId)
    }

    @JvmStatic
    fun timestampedUrl(player: Player?, url: String, serviceId: Int): String? {
        if (player == null || serviceId != ServiceList.YouTube.serviceId) return null
        val item = player.currentItem ?: return null
        val queue = player.playQueue ?: return null
        val engine = player.getExoPlayer() ?: return null
        if (item.isDirectMedia || item.serviceId != serviceId || item.url != url ||
            queue.isDisposed || queue.item !== item || queue.index != engine.currentMediaItemIndex ||
            engine.playbackState == Media3Player.STATE_IDLE ||
            engine.isCurrentMediaItemLive || engine.isCurrentMediaItemDynamic
        ) {
            return null
        }
        val tag = MediaItemTag.from(engine.currentMediaItem).orElse(null) ?: return null
        if (tag !== player.currentMetadata || tag.serviceId != serviceId || tag.streamUrl != url ||
            tag.streamType == StreamType.LIVE_STREAM || tag.streamType == StreamType.AUDIO_LIVE_STREAM
        ) {
            return null
        }
        val position = engine.contentPosition
        if (position < 0) return null
        return TimestampedUrl.atPosition(url, serviceId, position, false)
    }
}
