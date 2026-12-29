// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.fragments.list.search

import android.view.Menu
import android.view.MenuItem
import org.schabi.newpipe.R

/** Keep the field width stable while the keyboard, suggestions and results change. */
internal object SearchToolbarActions {
    @JvmStatic
    fun useOverflow(widthDp: Int, tv: Boolean) = !tv && widthDp in 1 until 600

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
