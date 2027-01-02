/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Application
import android.view.ContextThemeWrapper
import androidx.appcompat.widget.SearchView
import androidx.appcompat.widget.Toolbar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ExpandableSearchViewTest {
    @Test
    fun rebuildingThePlayerMenuKeepsFilteredRowsUntilExplicitCollapse() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)
        for (layout in listOf(R.menu.menu_local_playlist, R.menu.menu_playlist)) {
            val toolbar = Toolbar(context)
            val changes = mutableListOf<String>()
            var expanded = false
            fun install(): android.view.MenuItem {
                toolbar.inflateMenu(layout)
                val item = toolbar.menu.findItem(R.id.menu_item_search_content)
                ExpandableSearchViewHelper.configure(item, "Filter", changes.lastOrNull().orEmpty(), expanded, { changes.add(it) }, { expanded = it })
                return item
            }
            val item = install()
            assertTrue(item.expandActionView())
            (item.actionView as SearchView).setQuery("lesson", false)
            assertTrue(expanded)
            toolbar.menu.clear()
            assertEquals(listOf("lesson"), changes)
            val restored = install()
            assertTrue(restored.isActionViewExpanded)
            assertEquals("lesson", (restored.actionView as SearchView).query.toString())
            assertEquals(listOf("lesson"), changes)
            assertFalse(restored.actionView!!.hasFocus())
            assertTrue(restored.collapseActionView())
            assertFalse(expanded)
            assertEquals(listOf("lesson", ""), changes)
        }
    }
}
