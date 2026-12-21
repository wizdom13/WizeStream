// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.ui

import android.app.Application
import android.view.ContextThemeWrapper
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.junit.Assert.assertEquals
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
