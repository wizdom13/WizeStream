/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.Context
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

/** Adult self-confirmation controls catalog visibility, independently of playback settings. */
object PluginNsfwPreferences {
    private const val AGE_CONFIRMED = "plugins_nsfw_age_confirmed"

    fun isVisible(context: Context): Boolean {
        if (KidsMode.isEnabled(context)) return false
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        return preferences.getBoolean(context.getString(R.string.plugins_show_nsfw_key), false) &&
            preferences.getBoolean(AGE_CONFIRMED, false)
    }

    fun canEnable(context: Context): Boolean = PluginManager.isEnabled(context) && PluginManager.canManage(context) && !KidsMode.isEnabled(context)

    fun confirmAdult(context: Context, profileId: String): Boolean {
        if (!canEnable(context) || ProfileManager.getActiveProfileId(context) != profileId) return false
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(context.getString(R.string.plugins_show_nsfw_key), true)
            .putBoolean(AGE_CONFIRMED, true)
            .apply()
        return true
    }

    fun hide(context: Context) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(context.getString(R.string.plugins_show_nsfw_key), false)
            .remove(AGE_CONFIRMED)
            .apply()
    }
}
