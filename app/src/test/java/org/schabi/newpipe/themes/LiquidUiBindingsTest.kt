/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.themes

import android.app.Application
import android.graphics.drawable.ColorDrawable
import android.view.ContextThemeWrapper
import android.view.View
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LiquidUiBindingsTest {
    @Test
    fun glassChangesPresentationWithoutReplacingActionsOrPadding() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit().clear().commit()
        val original = ColorDrawable(0xff222222.toInt())
        val view = View(context).apply {
            background = original
            setPaddingRelative(1, 2, 3, 4)
            isFocusable = true
            contentDescription = "Action"
        }
        var clicks = 0
        view.setOnClickListener { clicks++ }
        LiquidUiBindings.surface(view, 20f)
        assertSame(original, view.background)
        prefs.edit().putString(LiquidAppearance.STYLE_KEY, SurfaceStyle.GLASS.value).commit()
        LiquidUiBindings.surface(view, 20f)
        assertNotSame(original, view.background)
        assertEquals(listOf(1, 2, 3, 4), listOf(view.paddingStart, view.paddingTop, view.paddingEnd, view.paddingBottom))
        assertTrue(view.isFocusable)
        assertEquals("Action", view.contentDescription)
        view.performClick()
        assertEquals(1, clicks)
        val installed = view.background
        LiquidUiBindings.surface(view, 20f)
        assertSame(installed, view.background)
        prefs.edit().putString(LiquidAppearance.STYLE_KEY, SurfaceStyle.MINIMAL.value).commit()
        LiquidUiBindings.surface(view, 20f)
        assertNotSame(installed, view.background)
        prefs.edit().putString(LiquidAppearance.STYLE_KEY, SurfaceStyle.CLASSIC.value).commit()
        LiquidUiBindings.surface(view, 20f)
        assertSame(original, view.background)
        assertEquals(listOf(1, 2, 3, 4), listOf(view.paddingStart, view.paddingTop, view.paddingEnd, view.paddingBottom))
        view.performClick()
        assertEquals(2, clicks)
        prefs.edit().clear().commit()
    }
}
