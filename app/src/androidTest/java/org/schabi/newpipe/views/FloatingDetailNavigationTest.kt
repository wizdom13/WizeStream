/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.views

import android.view.ViewGroup
import androidx.core.graphics.Insets
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R

class FloatingDetailNavigationTest {
    @Test
    fun detailBarUsesSamePreferenceWithoutReplacingMenuOrThemeBackground() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val preferences = PreferenceManager.getDefaultSharedPreferences(activity)
                val styleKey = activity.getString(R.string.bottom_navigation_style_key)
                val spacingKey = activity.getString(R.string.floating_navigation_spacing_key)
                val oldStyle = preferences.getString(styleKey, null)
                val oldSpacing = preferences.all[spacingKey] as? Int
                val container = android.widget.FrameLayout(activity)
                val navigation = FloatingBottomNavigationView(activity).apply {
                    id = R.id.detail_navigation
                    layoutParams = android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        resources.getDimensionPixelSize(R.dimen.video_detail_navigation_height)
                    )
                    inflateMenu(R.menu.video_detail_navigation)
                }
                container.addView(navigation)
                activity.addContentView(container, ViewGroup.LayoutParams(600, 200))
                val background = navigation.background
                val selected = navigation.selectedItemId
                val count = navigation.menu.size()
                try {
                    preferences.edit().putString(styleKey, "floating").putInt(spacingKey, 24).commit()
                    navigation.applySystemInsets(0, 0, 0, 0, Insets.of(0, 0, 0, 20))
                    val gap = (24 * activity.resources.displayMetrics.density + 0.5f).toInt()
                    assertTrue(navigation.clipToOutline)
                    assertEquals(gap, navigation.floatingBottomSpacing)
                    assertEquals(20 + gap, (navigation.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)
                    preferences.edit().putString(styleKey, "classic").commit()
                    assertEquals(0, navigation.floatingBottomSpacing)
                    assertEquals(20, (navigation.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)
                    assertEquals(selected, navigation.selectedItemId)
                    assertEquals(count, navigation.menu.size())
                    assertSame(background, navigation.background)
                } finally {
                    preferences.edit().apply {
                        if (oldStyle == null) remove(styleKey) else putString(styleKey, oldStyle)
                        if (oldSpacing == null) remove(spacingKey) else putInt(spacingKey, oldSpacing)
                    }.commit()
                    (container.parent as ViewGroup).removeView(container)
                }
            }
        }
    }
}
