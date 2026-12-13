/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.themes

import android.app.Application
import android.graphics.Color
import android.view.ContextThemeWrapper
import androidx.core.graphics.ColorUtils
import androidx.preference.PreferenceManager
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
class LiquidAppearanceTest {
    @Test
    fun defaultsAndMalformedPreferencesKeepClassicUsable() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit().clear().commit()
        assertEquals(LiquidAppearanceSettings(), LiquidAppearance.read(context))
        prefs.edit().putString(LiquidAppearance.STYLE_KEY, "invalid")
            .putString(LiquidAppearance.TRANSPARENCY_KEY, "bad")
            .putInt(LiquidAppearance.MOTION_KEY, 5).commit()
        assertEquals(LiquidAppearanceSettings(), LiquidAppearance.read(context))
        prefs.edit().putInt(LiquidAppearance.TRANSPARENCY_KEY, 200).commit()
        assertEquals(100, LiquidAppearance.read(context).transparency)
    }

    @Test
    fun glassDefaultsToBubblesButExplicitMotionAndThemePackRemainIndependent() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit().clear().commit()
        val pack = ThemePack("Existing palette", "Creator", lightAccent = "blue", darkAccent = "purple")
        ThemePacks.apply(context, pack)
        prefs.edit().putString(LiquidAppearance.STYLE_KEY, "glass").commit()
        assertEquals(MotionStyle.BUBBLE, LiquidAppearance.read(context).motion)
        prefs.edit().putString(LiquidAppearance.MOTION_KEY, "none").putBoolean(LiquidAppearance.BLUR_KEY, false).commit()
        assertEquals(MotionStyle.NONE, LiquidAppearance.read(context).motion)
        assertTrue(!LiquidAppearance.read(context).blur)
        prefs.edit().putString(LiquidAppearance.STYLE_KEY, "classic").commit()
        assertEquals(pack, ThemePacks.active(context))
        assertEquals(MotionStyle.NONE, LiquidAppearance.read(context).motion)
        prefs.edit().clear().commit()
    }

    @Test
    fun tintKeepsOrdinaryDarkAndLightTextReadableOverExtremeBackdrops() {
        for ((surface, ink) in listOf(Color.WHITE to Color.BLACK, Color.BLACK to Color.WHITE, 0xff222222.toInt() to Color.WHITE)) {
            val alpha = LiquidSurfaces.safeOpacity(surface, ink, 70)
            for (backdrop in listOf(Color.BLACK, Color.WHITE)) {
                val composite = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(surface, alpha * 255 / 100), backdrop)
                assertTrue(ColorUtils.calculateContrast(ink, composite) >= 4.5)
            }
        }
    }

    @Test
    fun classicLeavesBackgroundsAloneAndOlderDevicesUseLightweightFallback() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        assertNull(LiquidSurfaces.create(context, LiquidAppearanceSettings(), 20f))
        val glass = LiquidAppearanceSettings(surface = SurfaceStyle.GLASS)
        assertNotNull(LiquidSurfaces.create(context, glass, 20f))
        assertNotNull(LiquidSurfaces.create(context, glass.copy(surface = SurfaceStyle.MINIMAL), 20f))
        assertTrue(!LiquidAppearance.canBlur(context, glass))
    }
}
