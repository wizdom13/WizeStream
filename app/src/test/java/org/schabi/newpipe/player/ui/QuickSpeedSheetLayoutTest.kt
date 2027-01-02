// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.ui

import android.app.Application
import android.view.ContextThemeWrapper
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.slider.Slider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "land")
class QuickSpeedSheetLayoutTest {
    @Test
    fun stepButtonsAndSliderShareOneValueAndRespectBounds() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), com.google.android.material.R.style.Theme_Material3_DayNight)
        val changes = mutableListOf<Float>()
        val row = QuickSpeedSheet.speedControls(context, 1f) { changes.add(it) }
        val minus = row.getChildAt(0)
        val slider = row.getChildAt(1) as Slider
        val plus = row.getChildAt(2)
        assertTrue(changes.isEmpty())
        assertTrue(!minus.contentDescription.isNullOrBlank() && !plus.contentDescription.isNullOrBlank())
        plus.performClick()
        assertEquals(21f, slider.value, 0f)
        minus.performClick()
        assertEquals(listOf(1.05f, 1f), changes)
        slider.value = 6f
        minus.performClick()
        assertFalse(minus.isEnabled)
        assertTrue(plus.isEnabled)
        assertEquals(0.25f, changes.last(), 0f)
        slider.value = 79f
        plus.performClick()
        assertFalse(plus.isEnabled)
        assertTrue(minus.isEnabled)
        assertEquals(4f, changes.last(), 0f)
    }

    @Test
    fun landscapeStartsExpandedWithScrollableControls() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), com.google.android.material.R.style.Theme_Material3_DayNight)
        val sheet = BottomSheetDialog(context)
        val controls = LinearLayout(sheet.context)
        QuickSpeedSheet.installControls(sheet, controls)
        assertEquals(BottomSheetBehavior.STATE_EXPANDED, sheet.behavior.state)
        assertTrue(sheet.behavior.skipCollapsed)
        assertTrue(controls.parent is NestedScrollView)
    }
}
