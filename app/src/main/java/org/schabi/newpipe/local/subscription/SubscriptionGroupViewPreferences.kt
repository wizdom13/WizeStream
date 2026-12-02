/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.subscription

import android.content.Context
import androidx.preference.PreferenceManager

/** Group layouts are shared by all profiles and independent of video layouts. */
internal object SubscriptionGroupViewPreferences {
    const val KEY = "subscription_group_list_view_mode"
    const val LAYOUT_KEY = "subscription_group_layout"

    /** Missing or unknown values retain the old Boolean/theme/action-style resolution. */
    fun getLayout(context: Context): SubscriptionGroupLayout? {
        val value = PreferenceManager.getDefaultSharedPreferences(context).getString(LAYOUT_KEY, null)
        return SubscriptionGroupLayout.entries.firstOrNull { it.preferenceValue == value }
    }

    fun setLayout(context: Context, layout: SubscriptionGroupLayout) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putString(LAYOUT_KEY, layout.preferenceValue)
            .putBoolean(KEY, layout == SubscriptionGroupLayout.LIST)
            .apply()
    }

    /** Null leaves the initial layout to the theme until the user explicitly chooses a mode. */
    fun getListViewMode(context: Context): Boolean? {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        return if (preferences.contains(KEY)) preferences.getBoolean(KEY, true) else null
    }

    fun setListViewMode(context: Context, listViewMode: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context)
            .edit().remove(LAYOUT_KEY).putBoolean(KEY, listViewMode).apply()
    }
}
