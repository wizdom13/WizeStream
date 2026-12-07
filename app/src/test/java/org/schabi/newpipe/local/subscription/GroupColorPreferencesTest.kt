/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.app.Application
import android.graphics.Color
import android.os.Looper
import androidx.core.graphics.ColorUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.views.AccentColorPicker

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class GroupColorPreferencesTest {
    @Test
    fun colorsRemainIsolatedAndStaleProfileWritesAreRejected() {
        val context = RuntimeEnvironment.getApplication()
        val owner = ProfileManager.getActiveProfileId(context)
        val original = GroupColorPreferences(context, owner)
        val events = original.observe().test()
        try {
            assertTrue(original.set(7, Color.BLUE))
            assertTrue(original.set(8, Color.RED))
            assertFalse(original.set(-1, Color.GREEN))
            assertFalse(original.set(9, Color.TRANSPARENT))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(mapOf(7L to Color.BLUE, 8L to Color.RED), events.values().last())
            val other = checkNotNull(ProfileManager.createProfile(context, "Color fixture"))
            try {
                val second = GroupColorPreferences(context, other.id)
                assertNull(second.get(7))
                assertFalse(original.set(7, Color.GREEN))
                assertTrue(second.set(7, Color.GREEN))
                assertTrue(ProfileManager.setActiveProfile(context, owner))
                assertEquals(Color.BLUE, original.get(7))
                assertTrue(original.set(7, null))
                assertNull(original.get(7))
                assertEquals(Color.RED, original.get(8))
                assertEquals(Color.GREEN, second.get(7))
            } finally {
                ProfileManager.setActiveProfile(context, owner)
                ProfileManager.deleteProfile(context, other.id)
            }
        } finally {
            events.cancel()
            GroupColorPreferences.clearProfile(context, owner)
        }
    }

    @Test
    fun opaqueHexColorsAndContrastWorkOnLightAndDarkSurfaces() {
        assertEquals(Color.RED, AccentColorPicker.parse("ff0000"))
        assertEquals("#FF0000", AccentColorPicker.format(Color.RED))
        assertNull(AccentColorPicker.parse("#80FF0000"))
        assertNull(AccentColorPicker.parse("not a color"))
        for (surface in listOf(Color.WHITE, Color.BLACK, 0xFF777777.toInt())) {
            for (color in listOf(Color.YELLOW, Color.BLUE, surface)) {
                assertTrue(ColorUtils.calculateContrast(AccentColorPicker.readable(color, surface, 4.5), surface) >= 4.5)
                assertTrue(ColorUtils.calculateContrast(AccentColorPicker.readable(color, surface, 3.0), surface) >= 3.0)
            }
        }
        assertEquals(Color.BLACK, AccentColorPicker.readable(Color.BLACK, Color.WHITE, 4.5))
    }
}
