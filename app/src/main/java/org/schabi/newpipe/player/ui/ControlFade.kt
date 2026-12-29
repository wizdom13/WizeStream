// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.ui

import android.content.SharedPreferences

internal object ControlFade {
    @JvmStatic
    fun duration(prefs: SharedPreferences, showing: Boolean, original: Long): Long {
        if (original <= 0) return 0
        val key = if (showing) "player_fade_in" else "player_fade_out"
        return when (prefs.getString(key, "default")) {
            "instant" -> 0L
            "fast" -> 150L
            "gradual" -> 600L
            "custom" -> prefs.getInt(key + "_ms", 300).coerceIn(0, 2000).toLong()
            else -> original
        }
    }
}
