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

    @Test fun rejectsRepeatedAndReorderedPages() {
        val window = TagPageWindow()
        assertTrue(window.accept(0, rows(0)))
        assertFalse(window.accept(1, rows(0)))
        assertFalse(window.accept(1, rows(100).reversed()))
        assertTrue(window.accept(1, emptyList()))
        assertTrue(window.exhausted)
    }
}
