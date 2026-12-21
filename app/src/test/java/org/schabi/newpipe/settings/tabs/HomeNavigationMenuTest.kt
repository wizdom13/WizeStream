/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import android.app.Application
import android.view.ContextThemeWrapper
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeNavigationMenuTest {
    @Test
    fun returningHomeKeepsOnlyMatchingHomeItems() {
        val theme = com.google.android.material.R.style.Theme_Material3_DayNight
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), theme)
        val bar = BottomNavigationView(context)
        val entry = HomeNavigationMenu.Entry(10000, "Home", "Home", android.R.drawable.ic_menu_view, null)
        HomeNavigationMenu.render(bar, listOf(entry))
        val original = bar.menu.getItem(0)
        HomeNavigationMenu.clearForeignItems(bar)
        HomeNavigationMenu.render(bar, listOf(entry.copy()))
        assertSame(original, bar.menu.getItem(0))
        HomeNavigationMenu.render(bar, listOf(entry.copy(icon = 0)))
        assertNotSame(original, bar.menu.getItem(0))
        bar.menu.clear()
        bar.menu.add("Search")
        HomeNavigationMenu.clearForeignItems(bar)
        assertEquals(0, bar.menu.size())
    }
}
