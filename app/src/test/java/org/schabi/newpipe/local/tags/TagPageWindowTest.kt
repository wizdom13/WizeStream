/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagPageWindowTest {
    private fun rows(start: Int, size: Int = 100) = List(size) {
        val key = "%05d".format(start + it)
        CollectedTag(key, key, 1, 0, 0)
    }

    @Test fun retainsThreePagesAndReloadsEvictedAnchors() {
        val window = TagPageWindow()
        repeat(5) { assertTrue(window.accept(it, rows(it * 100))) }
        assertEquals(500, window.size)
        assertEquals(3, window.retainedPages)
        assertNull(window.item(0))
        assertEquals("00099", window.after(1)?.tagKey)
        assertTrue(window.accept(0, rows(0)))
        assertEquals("00000", window.item(0)?.tagKey)
        assertFalse(window.accept(1, rows(101)))
        assertTrue(window.accept(5, rows(500, 5)))
        assertTrue(window.exhausted)
        assertEquals(505, window.size)
    }

    @Test fun configurablePagesPrefetchAndRestoreThePreviousVisibleWindow() {
        val window = TagPageWindow(pageSize = 50)
        assertEquals(100, TagPageWindow().pageSize)
        assertEquals(0, window.pageToLoad(-1, -1))
        assertTrue(window.accept(0, rows(0, 50)))
        assertNull(window.pageToLoad(10, 33))
        assertEquals(1, window.pageToLoad(10, 34))
        assertTrue(window.accept(1, rows(50, 50)))
        assertEquals("00049", window.after(1)?.tagKey)
        assertEquals("00050", window.item(50)?.tagKey)
        window.releasePages()
        assertEquals(1, window.pageToLoad(55, 65))
        assertTrue(window.accept(1, rows(50, 50)))
        assertTrue(window.accept(2, rows(100, 3)))
        assertEquals(103, window.size)
        assertNull(window.pageToLoad(75, 102))
    }

    @Test fun savedOnlyFavoritesCanExtendTheListBeyondTheObservationBudget() {
        val window = TagPageWindow(favorites = setOf("saved"))
        val cap = TagObservationDao.MAX_OBSERVATIONS
        val pinned = CollectedTag("saved", "Saved", 0, 0, 0)
        assertTrue(window.accept(0, listOf(pinned) + rows(0, 99)))
        for (page in 1 until cap / 100) {
            assertTrue(window.accept(page, rows(page * 100 - 1)))
        }
        assertEquals(cap / 100, window.pageToLoad(cap - 5, cap - 1))
        assertTrue(window.accept(cap / 100, rows(cap - 1, 1)))
        assertEquals(cap + 1, window.size)
        assertTrue(window.exhausted)
    }

    @Test fun rejectsRepeatedAndReorderedPages() {
        val window = TagPageWindow()
        assertTrue(window.accept(0, rows(0)))
        assertFalse(window.accept(1, rows(0)))
        assertFalse(window.accept(1, rows(100).reversed()))
        assertTrue(window.accept(1, emptyList()))
        assertTrue(window.exhausted)
    }
}
