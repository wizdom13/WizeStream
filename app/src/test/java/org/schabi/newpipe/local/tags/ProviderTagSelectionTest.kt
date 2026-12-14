/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry
import org.schabi.newpipe.extractor.plugin.TagCatalogLimits

class ProviderTagSelectionTest {
    @Test
    fun selectionUsesExactIdsAndPreservesOrderAcrossPages() {
        val selection = ProviderTagSelection()
        val first = TagCatalogEntry("first", "Science", null)
        val other = TagCatalogEntry("second", "Science", 3)
        assertTrue(selection.toggle(first))
        assertTrue(selection.toggle(other))
        assertEquals(listOf(first, other), selection.entries)
        assertTrue(selection.contains("first"))
        assertTrue(selection.toggle(first.copy(label = "Changed label")))
        assertFalse(selection.contains("first"))
        assertEquals(listOf(other), selection.entries)
    }

    @Test
    fun selectionIsBoundedAndFavoritesAreNotDuplicatedInTheCatalog() {
        val entries = (0..TagCatalogLimits.MAX_SELECTIONS).map { TagCatalogEntry("id-$it", "Tag $it", null) }
        val selection = ProviderTagSelection()
        entries.dropLast(1).forEach { assertTrue(selection.toggle(it)) }
        assertFalse(selection.toggle(entries.last()))
        assertEquals(TagCatalogLimits.MAX_SELECTIONS, selection.entries.size)
        assertEquals(entries.drop(1), unfavoritedProviderTags(entries, listOf(entries.first())))
        selection.clear()
        assertTrue(selection.entries.isEmpty())
    }

    @Test
    fun sortingKeepsUnknownCountsUnknownAndDoesNotMutateProviderOrder() {
        val a = TagCatalogEntry("a", "Alpha", null)
        val b = TagCatalogEntry("b", "Beta", 2)
        val c = TagCatalogEntry("c", "Gamma", 10)
        val entries = listOf(b, a, c)
        assertEquals(entries, ProviderTagOrder.PROVIDER.arrange(entries))
        assertEquals(listOf(a, b, c), ProviderTagOrder.AZ.arrange(entries))
        assertEquals(listOf(c, b, a), ProviderTagOrder.ZA.arrange(entries))
        assertEquals(listOf(c, b, a), ProviderTagOrder.COUNT.arrange(entries))
        assertEquals(listOf(b, a, c), entries)
    }
}
