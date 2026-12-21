/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import android.view.Menu
import android.view.MenuItem
import androidx.core.view.MenuItemCompat
import com.google.android.material.navigation.NavigationBarView
import java.util.WeakHashMap

/** Keep presentation values only. The activity owns the menu and can outlive the fragment. */
object HomeNavigationMenu {
    data class Entry(val id: Int, val label: String, val description: String, val icon: Int, val color: Int?)

    private val bound = WeakHashMap<MenuItem, Entry>()

    @JvmStatic
    fun clearForeignItems(navigation: NavigationBarView) {
        val menu = navigation.menu
        if ((0 until menu.size()).any { menu.getItem(it) !in bound }) menu.clear()
    }

    @JvmStatic
    fun render(navigation: NavigationBarView, entries: List<Entry>) {
        val menu = navigation.menu
        HomeTabAccentBinder.prepareNavigation(navigation, entries.map { it.color })
        if (menu.size() == entries.size && entries.indices.all { matches(menu.getItem(it), entries[it], it) }) return

        menu.clear()
        entries.forEachIndexed { index, entry ->
            val item = menu.add(Menu.NONE, entry.id, index, entry.label)
            HomeTabAccentBinder.bindNavigationItem(navigation, item, entry.color, entry.icon)
            item.isCheckable = true
            MenuItemCompat.setContentDescription(item, entry.description)
            bound[item] = entry
        }
    }

    private fun matches(item: MenuItem, entry: Entry, index: Int): Boolean {
        return bound[item] == entry && item.itemId == entry.id && item.order == index &&
            item.title.toString() == entry.label && item.isCheckable &&
            MenuItemCompat.getContentDescription(item)?.toString() == entry.description &&
            (item.icon != null) == (entry.icon != 0)
    }
}
