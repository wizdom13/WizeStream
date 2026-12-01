/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

/** A display-shape correction, independent of fitting or cropping that shape into the viewport. */
object DisplayAspectRatio {
    const val KEY = "player_display_aspect_ratio"
    const val ORIGINAL = "original"
    val presets = listOf(ORIGINAL, "1:1", "4:3", "16:9", "18:9", "21:9")

    /** Ratios are limited to 1:4 through 4:1; malformed persisted values restore Original. */
    fun parse(value: String?): Float? {
        if (value == ORIGINAL) return 0f
        val parts = value?.split(':') ?: return null
        if (parts.size != 2) return null
        val width = parts[0].trim().toDoubleOrNull() ?: return null
        val height = parts[1].trim().toDoubleOrNull() ?: return null
        if (!width.isFinite() || !height.isFinite() || width !in 0.01..10_000.0 || height !in 0.01..10_000.0) return null
        val ratio = width / height
        return ratio.takeIf { it in 0.25..4.0 }?.toFloat()
    }

    fun sanitize(value: String?): String = value?.takeIf { parse(it) != null } ?: ORIGINAL
}
