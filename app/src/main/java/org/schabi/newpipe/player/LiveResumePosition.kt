/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import androidx.media3.common.Timeline
import org.schabi.newpipe.database.stream.model.LiveResumeEntity

/** An absolute program time with a stable presentation identity, never a sliding-window offset. */
internal data class LiveResumePosition(val presentationStartMs: Long, val positionTimeMs: Long, val savedAtMs: Long) {
    fun resolve(window: Timeline.Window, allowZeroPresentation: Boolean = false): Long? {
        if (!hasAnchors(window, allowZeroPresentation) || presentationStartMs != window.presentationStartTimeMs ||
            positionTimeMs < window.windowStartTimeMs
        ) {
            return null
        }
        val position = positionTimeMs - window.windowStartTimeMs
        return position.takeIf { it in 0..window.defaultPositionMs }
    }

    companion object {
        fun from(entity: LiveResumeEntity) = LiveResumePosition(entity.presentationStartMs, entity.positionTimeMs, entity.savedAtMs)

        fun hasAnchors(window: Timeline.Window, allowZeroPresentation: Boolean = false): Boolean = !window.isPlaceholder &&
            window.isLive && window.isDynamic && window.isSeekable &&
            (window.presentationStartTimeMs > 0 || allowZeroPresentation && window.presentationStartTimeMs == 0L) &&
            window.windowStartTimeMs >= window.presentationStartTimeMs &&
            window.durationMs > 0 && window.defaultPositionMs in 0..window.durationMs

        fun capture(window: Timeline.Window, position: Long, now: Long, allowZeroPresentation: Boolean = false): LiveResumePosition? {
            if (!hasAnchors(window, allowZeroPresentation) || position < 0 || position >= window.defaultPositionMs - LIVE_TOLERANCE_MS ||
                window.windowStartTimeMs > Long.MAX_VALUE - position
            ) {
                return null
            }
            return LiveResumePosition(window.presentationStartTimeMs, window.windowStartTimeMs + position, now)
        }

        private const val LIVE_TOLERANCE_MS = 1_000L
    }
}
