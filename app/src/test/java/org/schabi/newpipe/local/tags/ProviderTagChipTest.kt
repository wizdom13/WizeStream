/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.app.Application
import android.graphics.Typeface
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.ContextThemeWrapper
import com.google.android.material.color.MaterialColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ProviderTagChipTest {
    @Test
    fun selectionAndFavoriteUseIndependentLeadingAndTrailingIndicators() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val entry = TagCatalogEntry("science", "Science", null)
        val ordinary = providerTagChip(context, entry, false, false, {}, {})
        assertFalse(ordinary.isChecked)
        assertFalse(ordinary.isCloseIconVisible)
        assertFalse(hasBoldLabel(ordinary.text))

        val selected = providerTagChip(context, entry, true, false, {}, {})
        assertTrue(selected.isChecked)
        assertTrue(hasBoldLabel(selected.text))
        assertFalse(selected.isCloseIconVisible)

        val unselectedFavorite = providerTagChip(context, entry, false, true, {}, {})
        assertFalse(unselectedFavorite.isChecked)
        assertFalse(hasBoldLabel(unselectedFavorite.text))
        assertTrue(unselectedFavorite.isCloseIconVisible)

        val favorite = providerTagChip(context, entry, true, true, {}, {})
        assertTrue(favorite.isChecked)
        assertTrue(hasBoldLabel(favorite.text))
        assertTrue(favorite.isCheckedIconVisible)
        assertTrue(favorite.isCloseIconVisible)
        assertEquals(
            MaterialColors.getColor(favorite, com.google.android.material.R.attr.colorSecondaryContainer),
            favorite.chipBackgroundColor!!.defaultColor
        )
        assertEquals("Science", favorite.text.toString())
    }

    private fun hasBoldLabel(label: CharSequence): Boolean {
        if (label !is Spanned) return false
        return label.getSpans(0, label.length, StyleSpan::class.java).any {
            it.style == Typeface.BOLD && label.getSpanStart(it) == 0 && label.getSpanEnd(it) == label.length
        }
    }
}
