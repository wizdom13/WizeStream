// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player

import android.content.SharedPreferences

/** App-wide playback override. Never changes a channel preference or Android's media volume. */
internal object AppPlaybackMute {
    const val KEY = "app_playback_muted"

    fun enabled(preferences: SharedPreferences): Boolean = preferences.getBoolean(KEY, false)

    fun toggle(preferences: SharedPreferences) {
        preferences.edit().putBoolean(KEY, !enabled(preferences)).apply()
    }

    fun outputMuted(preferences: SharedPreferences, localMute: Boolean): Boolean = localMute || enabled(preferences)
}
