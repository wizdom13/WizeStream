/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.content.Context
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

/** Only persists the presentation of quick filters; chip selection and bypass remain transient. */
object QuickFilterVisibilityPreferences {
    private const val FILE = "quick_filter_visibility"

    private fun historyKey(profileId: String) = "$profileId:history"
    private fun playlistKey(profileId: String, playlistId: Long) = "$profileId:playlist:$playlistId"

    private fun preferences(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    @JvmStatic
    fun historyCollapsed(context: Context, profileId: String): Boolean = preferences(context).getBoolean(historyKey(profileId), false)

    @JvmStatic
    fun playlistCollapsed(context: Context, profileId: String, playlistId: Long): Boolean = preferences(context).getBoolean(playlistKey(profileId, playlistId), false)

    @JvmStatic
    fun setHistoryCollapsed(context: Context, profileId: String, collapsed: Boolean) {
        setCollapsed(context, profileId, historyKey(profileId), collapsed)
    }

    @JvmStatic
    fun setPlaylistCollapsed(context: Context, profileId: String, playlistId: Long, collapsed: Boolean) {
        setCollapsed(context, profileId, playlistKey(profileId, playlistId), collapsed)
    }

    private fun remoteKey(profileId: String, serviceId: Int, channel: Boolean) = "$profileId:remote:$serviceId:${if (channel) "channel" else "playlist"}"

    @JvmStatic
    @JvmOverloads
    fun remoteCollapsed(context: Context, profileId: String, serviceId: Int, channel: Boolean, tv: Boolean = false): Boolean = preferences(context).getBoolean(remoteKey(profileId, serviceId, channel), channel && tv)

    @JvmStatic
    fun setRemoteCollapsed(context: Context, profileId: String, serviceId: Int, channel: Boolean, collapsed: Boolean) {
        setCollapsed(context, profileId, remoteKey(profileId, serviceId, channel), collapsed, keepExpanded = channel)
    }

    private fun setCollapsed(context: Context, profileId: String, key: String, collapsed: Boolean, keepExpanded: Boolean = false) {
        if (IncognitoMode.isEnabled(context) || ProfileManager.getActiveProfileId(context) != profileId) {
            return
        }
        val editor = preferences(context).edit()
        // On TV an absent channel preference means collapsed. Record an explicit expansion.
        if (collapsed || keepExpanded) {
            editor.putBoolean(key, collapsed)
        } else {
            editor.remove(key)
        }
        editor.apply()
    }

    @JvmStatic
    fun clearPlaylist(context: Context, profileId: String, playlistId: Long) {
        preferences(context).edit().remove(playlistKey(profileId, playlistId)).apply()
    }

    @JvmStatic
    fun clearProfile(context: Context, profileId: String) {
        val preferences = preferences(context)
        val editor = preferences.edit()
        preferences.all.keys.filter { it.startsWith("$profileId:") }.forEach(editor::remove)
        editor.apply()
    }
}
