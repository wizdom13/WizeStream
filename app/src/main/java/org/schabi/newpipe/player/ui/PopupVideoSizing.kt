package org.schabi.newpipe.player.ui

import androidx.media3.common.VideoSize
import kotlin.math.roundToInt
import org.schabi.newpipe.player.Player

/** Bounds a popup to the display without cropping portrait video or changing stored user width. */
internal object PopupVideoSizing {
    data class Size(val width: Int, val height: Int)

    /** Retained geometry is valid only for the engine's current queue item. */
    @JvmStatic
    fun retainedVideoSize(player: Player): VideoSize? {
        val item = player.currentItem ?: return null
        if (player.currentStreamInfo.map { it.isSpherical }.orElse(false)) return null
        return player.knownVideoSizeForCurrentItem("${item.serviceId}:${item.url}")
    }

    @JvmStatic
    fun fit(
        requestedWidth: Int,
        availableWidth: Int,
        availableHeight: Int,
        minimumWidth: Int,
        videoAspectRatio: Float,
        minimumHeight: Int = 0
    ): Size {
        val maxWidth = availableWidth.coerceAtLeast(1)
        val maxHeight = availableHeight.coerceAtLeast(1)
        val effectiveRatio = videoAspectRatio.takeIf { it.isFinite() && it > 0.1f }
            ?.takeIf { it < 1.0f } ?: (16f / 9f)
        val minWidth = minimumWidth.coerceIn(1, maxWidth)
        val wantedWidth = requestedWidth.coerceIn(minWidth, maxWidth)
        val minHeight = minimumHeight.coerceIn(1, maxHeight)
        val wantedHeight = (wantedWidth / effectiveRatio).roundToInt().coerceAtLeast(minHeight)
        if (wantedHeight <= maxHeight) {
            return Size(wantedWidth, wantedHeight)
        }
        val reducedWidth = (maxHeight * effectiveRatio).roundToInt().coerceIn(1, wantedWidth)
        return Size(reducedWidth, (reducedWidth / effectiveRatio).roundToInt().coerceIn(1, maxHeight))
    }
}
