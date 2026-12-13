package org.schabi.newpipe.player.ui

import kotlin.math.roundToLong

internal object SponsorBlockSegmentRange {
    fun initial(position: Double, duration: Double): Pair<Double, Double> {
        require(duration.isFinite() && duration > 0)
        val start = position.takeIf(Double::isFinite).orZero()
            .coerceIn(0.0, (duration - 0.001).coerceAtLeast(0.0))
        return start to (start + 5).coerceAtMost(duration)
    }

    fun validBounds(start: Double, end: Double, duration: Double): Boolean = duration.isFinite() && duration > 0 && start.isFinite() && end.isFinite() &&
        start >= 0 && start <= end && end <= duration

    fun previewMillis(seconds: Double?, duration: Double): Long? {
        if (seconds == null || !validBounds(seconds, seconds, duration) ||
            seconds > Long.MAX_VALUE / 1000.0
        ) {
            return null
        }
        return (seconds * 1000.0).roundToLong()
    }

    private fun Double?.orZero() = this ?: 0.0
}
