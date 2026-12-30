// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.fragments.list.search

import android.view.Menu
import android.view.MenuItem
import android.view.View
import org.schabi.newpipe.R

/** Keep the field width stable while the keyboard, suggestions and results change. */
internal object SearchToolbarActions {
    @JvmStatic
    fun useOverflow(widthDp: Int, tv: Boolean) = !tv && widthDp in 1 until 600

    // Measure the toolbar, not its weighted field: moving actions changes the field's own width.
    @JvmStatic
    fun useOverflow(container: View, tv: Boolean): Boolean {
        val toolbar = container.parent as? View
        val width = toolbar?.let { it.width - it.paddingLeft - it.paddingRight } ?: 0
        val resources = container.resources
        val widthDp = if (width > 0) (width / resources.displayMetrics.density).toInt() else resources.configuration.screenWidthDp
        return useOverflow(widthDp, tv)
    }

    @JvmStatic
    fun addToOverflow(menu: Menu, filtersAvailable: Boolean, filters: Runnable, voice: VoiceSearchController) {
        if (filtersAvailable) {
            menu.add(Menu.NONE, R.id.toolbar_search_filter, Menu.NONE, R.string.search_filters).apply {
                setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                setOnMenuItemClickListener {
                    filters.run()
                    true
                }
            }
        }
        // Keep the item in the menu even when hidden so the shared mute action knows this is compact search.
        menu.add(Menu.NONE, R.id.toolbar_search_voice, Menu.NONE, R.string.voice_search).apply {
            setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            isVisible = voice.isEnabled
            setOnMenuItemClickListener {
                voice.launch()
                true
            }
        }
    }
}
