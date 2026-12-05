/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.views

import kotlin.math.ceil

/** Keep moving messages wider than the viewport, without unbounded text or view allocations. */
object DanmakuBubbleLayout {
    private const val MAX_DISPLAY_CODE_POINTS = 2048
    private const val MAX_BUBBLE_WIDTH = 16384
    private const val MAX_DURATION_MS = 30_000L

    @JvmStatic
    fun displayText(text: String, moving: Boolean): String {
        val count = text.codePointCount(0, text.length)
        val end = text.offsetByCodePoints(0, minOf(count, MAX_DISPLAY_CODE_POINTS))
        val bounded = text.substring(0, end) + if (end < text.length) "…" else ""
        return if (moving) bounded.replace('\r', ' ').replace('\n', ' ') else bounded
    }

    @JvmStatic
    fun width(viewport: Int, measured: Float, padding: Int, moving: Boolean): Int {
        val maximum = if (moving) MAX_BUBBLE_WIDTH else viewport.coerceIn(1, MAX_BUBBLE_WIDTH)
        if (!measured.isFinite()) return maximum
        return (ceil(measured.toDouble()) + padding.coerceAtLeast(0)).coerceIn(1.0, maximum.toDouble()).toInt()
    }

    @JvmStatic
    fun fontScale(value: Double): Float = value.takeIf { it.isFinite() }?.coerceIn(0.75, 2.0)?.toFloat() ?: 1f

    @JvmStatic
    fun maxBubbles(rows: Int): Int = rows.coerceIn(1, 12) * 4

    @JvmStatic
    fun duration(base: Long, viewport: Int, bubble: Int, moving: Boolean): Long {
        val bounded = base.coerceIn(1L, MAX_DURATION_MS)
        if (!moving || viewport <= 0 || bubble <= viewport) return bounded
        // Preserve the approximate scrolling speed for longer bubbles, with a hard ceiling.
        val factor = (viewport.toDouble() + bubble) / (2.0 * viewport)
        return (bounded * factor).coerceAtMost(MAX_DURATION_MS.toDouble()).toLong()
    }
}
