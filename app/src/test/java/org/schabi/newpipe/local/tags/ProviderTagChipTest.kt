/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.app.Application
import android.graphics.Typeface
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.ContextThemeWrapper
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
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

    @Test
    fun selectionReusesEveryChipOnAnUnchangedPage() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val group = ChipGroup(context)
        val entries = List(100) { TagCatalogEntry("id-$it", "Tag $it", null) }
        val selection = ProviderTagSelection()
        fun render(enabled: Boolean) {
            renderProviderTagChips(group, entries, false, enabled, selection::contains, { selection.toggle(it) }, {})
        }
        render(true)
        val original = entries.indices.map { group.getChildAt(it) as Chip }
        original[47].performClick()
        render(true)
        original.forEachIndexed { index, chip ->
            assertSame(chip, group.getChildAt(index))
            assertEquals(index == 47, chip.isChecked)
            assertEquals(index == 47, hasBoldLabel(chip.text))
        }
        render(false)
        original.forEachIndexed { index, chip ->
            assertSame(chip, group.getChildAt(index))
            assertFalse(chip.isEnabled)
        }
        render(true)
        assertTrue(original.all { it.isEnabled })
    }

    @Test
    fun rejectedSelectionRestoresCheckWithoutRecreatingChip() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val group = ChipGroup(context)
        val entries = List(9) { TagCatalogEntry("id-$it", "Tag $it", null) }
        val selection = ProviderTagSelection()
        entries.take(8).forEach { selection.toggle(it) }
        fun render() {
            renderProviderTagChips(group, entries, true, true, selection::contains, { selection.toggle(it) }, {})
        }
        render()
        val last = group.getChildAt(8) as Chip
        last.performClick()
        render()
        assertSame(last, group.getChildAt(8))
        assertFalse(last.isChecked)
        assertFalse(hasBoldLabel(last.text))
        assertTrue(last.isCloseIconVisible)
        assertEquals(8, selection.entries.size)
    }

    @Test
    fun changedMetadataOrOrderReplacesOldPageAndRetirementClearsIt() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val group = ChipGroup(context)
        val entries = listOf(TagCatalogEntry("a", "Alpha", null), TagCatalogEntry("b", "Beta", null))
        fun render(tags: List<TagCatalogEntry>) {
            renderProviderTagChips(group, tags, false, true, { false }, {}, {})
        }
        render(entries)
        val first = group.getChildAt(0)
        render(entries.reversed())
        assertNotSame(first, group.getChildAt(1))
        assertEquals("Beta", (group.getChildAt(0) as Chip).text.toString())
        render(listOf(entries[1].copy(label = "New Beta"), entries[0]))
        assertEquals("New Beta", (group.getChildAt(0) as Chip).text.toString())
        render(emptyList())
        assertEquals(0, group.childCount)
    }

    private fun hasBoldLabel(label: CharSequence): Boolean {
        if (label !is Spanned) return false
        return label.getSpans(0, label.length, StyleSpan::class.java).any {
            it.style == Typeface.BOLD && label.getSpanStart(it) == 0 && label.getSpanEnd(it) == label.length
        }
    }
}
