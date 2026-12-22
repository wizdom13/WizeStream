/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.learning

import android.app.Application
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.ContextThemeWrapper
import android.widget.ListView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.divider.MaterialDividerItemDecoration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 35], application = Application::class)
class NoteDividersTest {
    @Test
    fun notesAndDialogsUseMatchingVisibleDividersWithoutATrailingDecoration() {
        for (theme in listOf(R.style.LightTheme, R.style.DarkTheme, R.style.BlackTheme, R.style.MonochromeTheme)) {
            val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), theme)
            val notes = RecyclerView(context)
            NoteDividers.install(notes)
            val decoration = notes.getItemDecorationAt(0) as MaterialDividerItemDecoration
            assertEquals(RecyclerView.VERTICAL, decoration.orientation)
            assertFalse(decoration.isLastItemDecorated)
            assertTrue(decoration.dividerThickness > 0)
            assertTrue(Color.alpha(decoration.dividerColor) > 0)

            val dialog = ListView(context)
            // DialogFragment.onStart runs again when the app returns to the foreground.
            repeat(2) { NoteDividers.install(dialog) }
            assertEquals(decoration.dividerColor, (dialog.divider as ColorDrawable).color)
            assertEquals(decoration.dividerThickness, dialog.dividerHeight)
        }
    }
}
