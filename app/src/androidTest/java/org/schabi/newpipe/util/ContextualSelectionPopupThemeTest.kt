/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.util

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.widget.TextView
import androidx.appcompat.R as AppCompatR
import androidx.appcompat.view.ContextThemeWrapper
import androidx.appcompat.widget.ListPopupWindow
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.R as MaterialR
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R

@RunWith(AndroidJUnit4::class)
class ContextualSelectionPopupThemeTest {
    @Test
    fun actionModeOverflowInheritsActivePaletteAndRendersTheSharedMenuSurface() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val modes = listOf(
                R.style.LightTheme to Configuration.UI_MODE_NIGHT_NO,
                R.style.DarkTheme to Configuration.UI_MODE_NIGHT_YES,
                R.style.BlackTheme to Configuration.UI_MODE_NIGHT_YES
            )
            val palettes = listOf(
                0,
                R.style.ThemeOverlay_wizestream_ThemeColor_Orange,
                // Simulate an activity with Material You colors already applied.
                R.style.ThemeOverlay_wizestream_TestPalette
            )
            modes.forEach { (theme, nightMode) ->
                palettes.forEach { palette ->
                    val configuration = Configuration(context.resources.configuration).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
                    }
                    val host = ContextThemeWrapper(context.createConfigurationContext(configuration), theme)
                    if (palette != 0) host.theme.applyStyle(palette, true)
                    if (theme == R.style.BlackTheme) host.theme.applyStyle(R.style.ThemeOverlay_wizestream_BlackSurfaces, true)
                    assertPopup(host)
                }
            }
        }
    }

    private fun assertPopup(host: Context) {
        // AbsActionBarView resolves actionBarPopupTheme before constructing the overflow presenter.
        val overlay = resource(host, AppCompatR.attr.actionBarPopupTheme)
        assertEquals(R.style.ContextualSelectionPopupTheme, overlay)
        val popup = ContextThemeWrapper(host, overlay)
        listOf(
            AppCompatR.attr.colorPrimary,
            MaterialR.attr.colorSurface,
            MaterialR.attr.colorSurfaceContainer,
            MaterialR.attr.colorOnSurface,
            MaterialR.attr.colorOnSurfaceVariant
        ).forEach { attr -> assertEquals(color(host, attr), color(popup, attr)) }

        val title = TextView(popup)
        title.setTextAppearance(resource(popup, AppCompatR.attr.textAppearanceLargePopupMenu))
        assertEquals(color(host, MaterialR.attr.colorOnSurface), title.currentTextColor)

        // The overflow presenter uses actionOverflowMenuStyle, not the regular popupMenuStyle.
        val window = ListPopupWindow(popup, null, AppCompatR.attr.actionOverflowMenuStyle)
        val background = checkNotNull(window.background)
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        try {
            background.setBounds(0, 0, bitmap.width, bitmap.height)
            background.draw(Canvas(bitmap))
            assertEquals(color(host, MaterialR.attr.colorSurfaceContainer), bitmap.getPixel(48, 48))
        } finally {
            bitmap.recycle()
            window.dismiss()
        }
    }

    private fun resource(context: Context, attribute: Int): Int {
        val values = context.obtainStyledAttributes(intArrayOf(attribute))
        return try {
            values.getResourceId(0, 0).also { check(it != 0) }
        } finally {
            values.recycle()
        }
    }

    private fun color(context: Context, attribute: Int): Int {
        val values = context.obtainStyledAttributes(intArrayOf(attribute))
        return try {
            checkNotNull(values.getColorStateList(0)).defaultColor
        } finally {
            values.recycle()
        }
    }
}
