/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.ImageView
import androidx.core.view.MenuItemCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.navigationrail.NavigationRailView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R

@RunWith(AndroidJUnit4::class)
class HomeTabNavigationAccentRenderingTest {
    @Test
    fun firstAndLastIconsRenderTheirOwnColorsBeforeAndAfterSelection() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.DarkTheme)
            for (navigation in listOf(BottomNavigationView(context), NavigationRailView(context))) {
                val defaultTint = ColorStateList.valueOf(Color.WHITE)
                navigation.itemIconTintList = defaultTint
                val colors = listOf(Color.CYAN, null, Color.MAGENTA)
                HomeTabAccentBinder.prepareNavigation(navigation, colors)
                // Match the production construction order: no later menu addition can
                // repair a stale drawable on the final destination.
                colors.forEachIndexed { index, color ->
                    val item = navigation.menu.add(0, index + 1, index, "Section ${index + 1}")
                    HomeTabAccentBinder.bindNavigationItem(navigation, item, color, R.drawable.ic_tv)
                    item.isCheckable = true
                }
                for (selected in listOf(1, 3)) {
                    navigation.selectedItemId = selected
                    assertEquals(selected, navigation.selectedItemId)
                    for (id in 1..3) {
                        assertRenderedTint(navigation, id)
                    }
                }
                navigation.menu.clear()
                HomeTabAccentBinder.prepareNavigation(navigation, listOf(null))
                assertEquals(defaultTint, navigation.itemIconTintList)
                val reset = navigation.menu.add(0, 1, 0, "Reset")
                HomeTabAccentBinder.bindNavigationItem(navigation, reset, null, R.drawable.ic_tv)
                assertRenderedTint(navigation, 1, defaultTint)
            }
        }
    }

    private fun assertRenderedTint(navigation: NavigationBarView, itemId: Int, fallback: ColorStateList? = null) {
        val item = checkNotNull(navigation.menu.findItem(itemId))
        val itemView = checkNotNull(navigation.findViewById<View>(itemId))
        val icon = checkNotNull(itemView.findViewById<ImageView>(com.google.android.material.R.id.navigation_bar_item_icon_view))
        val drawable = checkNotNull(icon.drawable)
        val tint = checkNotNull(MenuItemCompat.getIconTintList(item) ?: fallback)
        val expected = tint.getColorForState(drawable.state, tint.defaultColor)
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val originalBounds = Rect(drawable.bounds)
        try {
            drawable.setBounds(0, 0, bitmap.width, bitmap.height)
            drawable.draw(Canvas(bitmap))
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            assertTrue("Navigation item $itemId must paint the configured tint", pixels.any { it == expected })
        } finally {
            drawable.bounds = originalBounds
            bitmap.recycle()
        }
    }
}
