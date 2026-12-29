/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import android.content.SharedPreferences
import android.os.Bundle
import androidx.core.content.edit
import org.schabi.newpipe.util.StreamFilterSelection

/** Presentation is saved per feed; bypassing its selected chips lasts only for that feed session. */
internal class FeedQuickFilterState(
    private val preferences: SharedPreferences,
    val profileId: String,
    private val groupId: Long,
    savedInstanceState: Bundle? = null
) {
    var enabled = savedInstanceState?.getBundle(SAVED_STATE)?.takeIf {
        it.getString(PROFILE) == profileId && it.getLong(GROUP) == groupId
    }?.getBoolean(ENABLED, true) ?: true
        get() = field && preferences.getBoolean("show_list_quick_filters", true)

    var collapsed = preferences.getBoolean(collapsedPreferenceKey(profileId, groupId), false)
        private set

    fun toggleCollapsed() {
        collapsed = !collapsed
        preferences.edit { putBoolean(collapsedPreferenceKey(profileId, groupId), collapsed) }
    }

    fun selection(saved: String): StreamFilterSelection = StreamFilterSelection.parse(if (enabled) saved else "")
        .forWatchHistory(preferences.getBoolean("enable_watch_history", true))

    fun save(outState: Bundle) {
        if (!preferences.getBoolean("show_list_quick_filters", true)) return
        outState.putBundle(
            SAVED_STATE,
            Bundle().apply {
                putString(PROFILE, profileId)
                putLong(GROUP, groupId)
                putBoolean(ENABLED, enabled)
            }
        )
    }

    companion object {
        private const val SAVED_STATE = "feed_quick_filters"
        private const val PROFILE = "profile"
        private const val GROUP = "group"
        private const val ENABLED = "enabled"

        private fun collapsedPreferenceKey(profileId: String, groupId: Long) = "feed_filters_collapsed_${profileId}_$groupId"
    }
}
