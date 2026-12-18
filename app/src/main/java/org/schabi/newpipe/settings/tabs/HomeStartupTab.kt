/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.settings.tabs

import android.content.Context
import android.content.res.ColorStateList
import android.widget.ImageView
import androidx.core.widget.ImageViewCompat
import androidx.preference.PreferenceManager
import com.google.android.material.color.MaterialColors
import java.util.function.IntSupplier
import org.schabi.newpipe.R

/** Stores a stable tab identity rather than a position that changes on reordering. */
object HomeStartupTab {
    private const val KEY = "home_startup_tab_json"

    @JvmStatic
    fun bind(button: ImageView, tabs: List<Tab>, index: Int, name: CharSequence, position: IntSupplier, changed: Runnable) {
        val context = button.context
        val pinned = preferredIndex(context, tabs)
        val active = index == pinned.coerceAtLeast(0)
        button.isSelected = active
        button.setImageResource(if (active) R.drawable.ic_home else R.drawable.ic_start_tab_outline)
        val color = if (active) androidx.appcompat.R.attr.colorPrimary else com.google.android.material.R.attr.colorOnSurfaceVariant
        ImageViewCompat.setImageTintList(button, ColorStateList.valueOf(MaterialColors.getColor(button, color)))
        val action = when {
            pinned == index -> R.string.home_tab_unpin_action
            active -> R.string.home_tab_first_action
            else -> R.string.home_tab_pin_action
        }
        button.contentDescription = context.getString(action, name)
        button.setOnClickListener {
            val current = position.asInt
            if (current in tabs.indices) {
                toggle(context, tabs, current)
                changed.run()
            }
        }
    }

    internal fun toggle(context: Context, tabs: List<Tab>, index: Int) {
        save(context, if (preferredIndex(context, tabs) == index) null else tabs[index])
    }

    @JvmStatic
    fun save(context: Context, tab: Tab?) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val editor = prefs.edit()
        if (tab == null) {
            editor.remove(KEY)
        } else {
            editor.putString(KEY, TabsJsonHelper.getJsonToSave(listOf(tab)))
        }
        editor.apply()
    }

    @JvmStatic
    fun preferredIndex(context: Context, visibleTabs: List<Tab>): Int {
        val stored = PreferenceManager.getDefaultSharedPreferences(context)
            .getString(KEY, null) ?: return -1
        val saved = runCatching { TabsJsonHelper.getTabsFromJson(stored).singleOrNull() }
            .getOrNull() ?: return -1
        return visibleTabs.indexOf(saved)
    }

    @JvmStatic
    fun startupIndex(context: Context, visibleTabs: List<Tab>): Int {
        return preferredIndex(context, visibleTabs).takeIf { it >= 0 } ?: 0
    }
}
