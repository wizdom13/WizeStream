/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry

class ProviderTagPagesTest {
    private fun page(number: Int) = List(100) { TagCatalogEntry("$number-$it", "Tag $it", null) }

    @Test
    fun cachedPagesNeverReplayAConsumedCursor() {
        val pages = ProviderTagPages()
        repeat(5) { pages.accept(page(it), "cursor-$it", first = it == 0) }
        assertTrue(pages.move(false))
        assertTrue(pages.move(false))
        assertFalse(pages.move(false))
        assertEquals(page(2), pages.entries)
        assertNull(pages.nextCursor)
        assertTrue(pages.move(true))
        assertNull(pages.nextCursor)
        assertTrue(pages.move(true))
        assertFalse(pages.move(true))
        assertEquals(page(4), pages.entries)
        assertEquals("cursor-4", pages.nextCursor)
    }

    @Test
    fun failedRefreshKeepsResultsButRetiresPaginationUntilSuccess() {
        val pages = ProviderTagPages()
        pages.accept(page(0), "old", first = true)
        pages.restart(keepVisible = true)
        assertEquals(page(0), pages.entries)
        assertNull(pages.nextCursor)
        pages.accept(page(1), "new", first = true)
        assertEquals(page(1), pages.entries)
        assertFalse(pages.hasPrevious)
        assertEquals("new", pages.nextCursor)
        pages.restart(keepVisible = false)
        assertTrue(pages.entries.isEmpty())
        assertFalse(pages.hasForward)
        assertNull(pages.nextCursor)
    }
}
