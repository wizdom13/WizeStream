/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import androidx.media3.common.VideoSize
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.mediasource.LoadedMediaSource
import org.schabi.newpipe.player.ui.FullscreenOrientationPolicy.VideoContentOrientation

/** Use the same displayed geometry as the surface, scoped to the actual active queue item. */
object FullscreenVideoOrientation {
    @JvmStatic
    fun classify(size: VideoSize): VideoContentOrientation = FullscreenOrientationPolicy.classifyDisplayedAspectRatio(
        PlayerVideoGeometry.calculate(size.width, size.height, size.unappliedRotationDegrees, size.pixelWidthHeightRatio)
    )

    @JvmStatic
    fun forCurrentItem(player: Player?): VideoContentOrientation {
        val item = player?.currentItem ?: return VideoContentOrientation.UNKNOWN
        val queue = player.playQueue ?: return VideoContentOrientation.UNKNOWN
        if (queue.item !== item) return VideoContentOrientation.UNKNOWN
        val key = "${item.serviceId}:${item.url}"
        player.knownVideoSizeForCurrentItem(key)?.let { size ->
            val orientation = classify(size)
            if (orientation != VideoContentOrientation.UNKNOWN) return orientation
        }
        // Before a decoder size is available, use selected-stream dimensions only when
        // the loaded media source proves that the metadata belongs to this queue item.
        val engine = player.getExoPlayer() ?: return VideoContentOrientation.UNKNOWN
        val tag = MediaItemTag.from(engine.currentMediaItem).orElse(null) ?: return VideoContentOrientation.UNKNOWN
        if (tag !== player.currentMetadata || queue.index != engine.currentMediaItemIndex) {
            return VideoContentOrientation.UNKNOWN
        }
        val source = tag.getMaybeExtras(Any::class.java).orElse(null) as? LoadedMediaSource
        if (source?.stream !== item) return VideoContentOrientation.UNKNOWN
        val stream = player.selectedVideoStream.orElse(null) ?: return VideoContentOrientation.UNKNOWN
        return FullscreenOrientationPolicy.classifyVideoContentOrientation(stream.width, stream.height, 1f)
    }
}
