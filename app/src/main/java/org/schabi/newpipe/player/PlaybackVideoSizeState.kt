/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import androidx.media3.common.MediaItem
import androidx.media3.common.VideoSize
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.mediasource.LoadedMediaSource
import org.schabi.newpipe.player.playqueue.PlayQueueItem

/** Keeps decoded dimensions with their source while video UIs are replaced or detached. */
internal class PlaybackVideoSizeState {
    private data class ItemKey(val serviceId: Int, val url: String) {
        fun encoded(): String = serviceId.toString() + ":" + url
    }

    private var itemKey: ItemKey? = null
    private var size: VideoSize? = null

    fun onMediaItemChanged(mediaItem: MediaItem?) {
        val key = MediaItemTag.from(mediaItem).map { tag ->
            // The loaded source owns the original queue URL even when extraction canonicalizes it.
            val source = tag.getMaybeExtras(Any::class.java).orElse(null) as? LoadedMediaSource
            source?.stream?.let { ItemKey(it.serviceId, it.url) } ?: ItemKey(tag.serviceId, tag.streamUrl)
        }.orElse(null)
        if (key != itemKey) {
            itemKey = key
            size = null
        }
    }

    fun onVideoSizeChanged(mediaItem: MediaItem?, videoSize: VideoSize) {
        onMediaItemChanged(mediaItem)
        if (itemKey != null && videoSize.width > 0 && videoSize.height > 0) {
            size = videoSize
        }
    }

    fun forCurrentItem(mediaItem: MediaItem?, currentItem: PlayQueueItem?, metadataStreamKey: String? = null): VideoSize? {
        onMediaItemChanged(mediaItem)
        if (currentItem == null || itemKey != ItemKey(currentItem.serviceId, currentItem.url)) {
            return null
        }
        val metadataKey = MediaItemTag.from(mediaItem).map { ItemKey(it.serviceId, it.streamUrl).encoded() }.orElse(null)
        if (metadataStreamKey != null && metadataStreamKey != itemKey?.encoded() && metadataStreamKey != metadataKey) {
            return null
        }
        return size
    }

    // A size callback can precede the media tag or the detail fragment. The first
    // rendered frame gives us another chance to deliver settled geometry to that UI.
    fun firstFrameSize(media: MediaItem?, current: PlayQueueItem?, decoded: VideoSize): VideoSize? {
        onMediaItemChanged(media)
        if (current == null || itemKey != ItemKey(current.serviceId, current.url)) return null
        return decoded.takeIf { it.width > 0 && it.height > 0 } ?: size
    }

    fun clear() {
        itemKey = null
        size = null
    }
}
