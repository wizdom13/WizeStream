/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import android.app.Application
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.Spanned
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import androidx.core.view.MenuItemCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.navigationrail.NavigationRailView
import com.google.android.material.tabs.TabLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeTabAccentBinderTest {
    @Test
    fun scrollableTabsRetainAccessibleNamesAndReturnToDefaultViews() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)
        val tabs = TabLayout(context)
        val tab = tabs.newTab()
        tabs.addTab(tab)
        HomeTabAccentBinder.bindTab(tab, "Named tab", R.drawable.ic_tv, HomeTabPresentation.DisplayMode.TEXT_ONLY, Color.YELLOW)
        val custom = tab.customView as ViewGroup
        assertEquals(View.GONE, custom.getChildAt(0).visibility)
        assertEquals(View.VISIBLE, custom.getChildAt(1).visibility)
        assertEquals("Named tab", tab.contentDescription)
        HomeTabAccentBinder.bindTab(tab, "Named tab", R.drawable.ic_tv, HomeTabPresentation.DisplayMode.ICON_AND_TEXT, Color.BLUE)
        assertEquals(View.VISIBLE, custom.getChildAt(0).visibility)
        assertEquals(View.VISIBLE, custom.getChildAt(1).visibility)
        HomeTabAccentBinder.bindTab(tab, "Named tab", R.drawable.ic_tv, HomeTabPresentation.DisplayMode.DEFAULT, null)
        assertNull(tab.customView)
        assertEquals("Named tab", tab.contentDescription)
    }

    @Test
    fun bottomAndRailPreserveDefaultTintWhileApplyingIndividualColors() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        for (navigation in listOf(BottomNavigationView(context), NavigationRailView(context))) {
            val defaults = ColorStateList.valueOf(Color.WHITE)
            navigation.itemIconTintList = defaults
            HomeTabAccentBinder.prepareNavigation(navigation, listOf(Color.YELLOW, null))
            assertNull(navigation.itemIconTintList)
            val colored = navigation.menu.add(0, 1, 0, "Colored").setIcon(R.drawable.ic_tv)
            val normal = navigation.menu.add(0, 2, 1, "Normal").setIcon(R.drawable.ic_tv)
            HomeTabAccentBinder.bindNavigationItem(navigation, colored, Color.YELLOW)
            HomeTabAccentBinder.bindNavigationItem(navigation, normal, null)
            assertNotNull(MenuItemCompat.getIconTintList(colored))
            assertTrue(colored.title is Spanned)
            assertEquals(defaults, MenuItemCompat.getIconTintList(normal))
            navigation.menu.clear()
            HomeTabAccentBinder.prepareNavigation(navigation, listOf(null, null))
            assertEquals(defaults, navigation.itemIconTintList)
        }
    }
}
