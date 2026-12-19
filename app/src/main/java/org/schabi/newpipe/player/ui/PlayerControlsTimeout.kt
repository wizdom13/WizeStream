package org.schabi.newpipe.player.ui

import android.content.Context
import android.content.SharedPreferences
import org.schabi.newpipe.R

internal object PlayerControlsTimeout {
    @JvmStatic
    @JvmOverloads
    fun delayMillis(context: Context, preferences: SharedPreferences, touch: Boolean, expanded: Boolean = false): Long {
        return when (preferences.getString(context.getString(R.string.player_controls_timeout_key), null)) {
            "never" -> -1

            "5" -> 5_000

            "10" -> 10_000

            "15" -> 15_000

            else -> when {
                !touch -> VideoPlayerUi.DPAD_CONTROLS_HIDE_TIME
                expanded -> 3_000L
                else -> VideoPlayerUi.DEFAULT_CONTROLS_HIDE_TIME
            }
        }
    }
}
