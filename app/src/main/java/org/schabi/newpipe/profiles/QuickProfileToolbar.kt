/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.profiles

import android.content.Context
import android.view.Menu
import android.view.MenuItem
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R

/** Only exposes an entry point; MainActivity retains the protected profile switch operation. */
object QuickProfileToolbar {
    @JvmStatic
    fun enabled(context: Context): Boolean {
        return PreferenceManager.getDefaultSharedPreferences(context).getBoolean(
            context.getString(R.string.quick_profile_toolbar_key),
            false
        )
    }

    internal fun shouldShow(enabled: Boolean, mainScreen: Boolean, contextualSearch: Boolean): Boolean {
        return enabled && mainScreen && !contextualSearch
    }

    @JvmStatic
    fun available(context: Context, mainScreen: Boolean, contextualSearch: Boolean): Boolean {
        return shouldShow(enabled(context), mainScreen, contextualSearch)
    }

    @JvmStatic
    fun prepareMenu(context: Context, menu: Menu, mainScreen: Boolean, contextualSearch: Boolean) {
        val show = available(context, mainScreen, contextualSearch)
        val existing = menu.findItem(R.id.action_quick_profile_selector)
        if (!show) {
            existing?.isVisible = false
            return
        }
        val item = existing ?: menu.add(
            Menu.NONE,
            R.id.action_quick_profile_selector,
            2,
            R.string.profiles_title
        )
        item.setIcon(ProfileManager.getActiveProfile(context).iconRes)
        // Keep search accessible and let narrow toolbars use their normal overflow.
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        item.isVisible = true
    }
}
