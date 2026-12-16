/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.View
import com.google.android.material.button.MaterialButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "mdpi")
class TagsHomeActionsTest {
    @Test
    fun actionsShareTheEntireRowWithOnlyThreeGaps() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val buttons = listOf("Follow", "Favorites", "Related", "Refresh").map { label ->
            MaterialButton(context).apply {
                text = label
                isAllCaps = false
            }
        }
        val row = tagActionRow(4, 4, *buttons.toTypedArray())
        for (width in listOf(296, 336, 359, 720)) {
            row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            row.layout(0, 0, width, row.measuredHeight)
            val widths = buttons.map { it.width }
            assertEquals(width, widths.sum() + 12)
            assertTrue(widths.max() - widths.min() <= 1)
            assertEquals(0, buttons.first().left)
            assertEquals(width, buttons.last().right)
            buttons.zipWithNext().forEach { (left, right) -> assertEquals(4, right.left - left.right) }
        }
    }

    @Test
    fun exactLookupAndKeywordSearchRemainDistinct() {
        assertEquals(TagSearchMode.EXACT, tagSearchMode(true, true, true))
        assertEquals(TagSearchMode.NONE, tagSearchMode(true, true, false))
        assertEquals(TagSearchMode.NONE, tagSearchMode(true, null, false))
        assertEquals(TagSearchMode.SERVICE, tagSearchMode(false, null, false))
        assertEquals(TagSearchMode.SERVICE, tagSearchMode(true, false, false))
        assertEquals(TagSearchMode.SERVICE, tagSearchMode(false, null, true))
    }
}
