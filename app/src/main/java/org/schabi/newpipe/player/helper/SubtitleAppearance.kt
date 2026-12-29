// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.helper

import android.content.Context
import androidx.media3.ui.CaptionStyleCompat
import androidx.preference.PreferenceManager

internal data class SubtitleAppearance(val percent: Int, val background: Int, val hex: String) {
    val foreground get() = hex.toInt(16) or 0xff000000.toInt()
    val backdrop get() = when (background) {
        0 -> 0
        1 -> 0x99000000.toInt()
        else -> 0xff000000.toInt()
    }
    val edge get() = if (androidx.core.graphics.ColorUtils.calculateLuminance(foreground) > 0.4) {
        0xff000000.toInt()
    } else {
        -1
    }

    fun style() = CaptionStyleCompat(foreground, backdrop, 0, CaptionStyleCompat.EDGE_TYPE_OUTLINE, edge, null)

    fun encode() = "$percent,$background,$hex"

    companion object {
        const val KEY = "subtitle_appearance"
        private val rgb = Regex("[0-9a-fA-F]{6}")

        @JvmStatic
        fun read(context: Context) = parse(PreferenceManager.getDefaultSharedPreferences(context).getString(KEY, null))

        fun parse(value: String?): SubtitleAppearance? {
            val fields = value?.split(',') ?: return null
            if (fields.size != 3) return null
            val percent = fields[0].toIntOrNull() ?: return null
            val background = fields[1].toIntOrNull() ?: return null
            val color = fields[2].trim().removePrefix("#")
            if (percent !in 50..200 || background !in 0..2 || !rgb.matches(color)) return null
            return SubtitleAppearance(percent, background, color)
        }
    }
}
