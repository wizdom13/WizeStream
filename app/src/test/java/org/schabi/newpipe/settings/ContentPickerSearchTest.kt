/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentPickerSearchTest {
    private data class Entry(val id: Int, val name: String?)

    @Test
    fun filteredRowsKeepTheirOriginalIdentityAndOrder() {
        val first = Entry(1, "Jazz")
        val second = Entry(2, "Classical")
        val third = Entry(3, "JAZZ")
        val model = ContentPickerSearch<Entry> { it.name }
        model.replace(listOf(first, second, third), " jazz ")
        assertEquals(listOf(1, 3), model.visible.map { it.id })
        assertSame(third, model.visible[1])
        model.filter("")
        assertEquals(listOf(first, second, third), model.visible)
    }

    @Test
    fun missingNamesRemainSelectableWithoutCrashingSearch() {
        val unnamed = Entry(1, null)
        val named = Entry(2, "Jazz")
        val model = ContentPickerSearch<Entry> { it.name }
        model.replace(listOf(unnamed, named), "jazz")
        assertEquals(listOf(named), model.visible)
        model.filter("")
        assertEquals(listOf(unnamed, named), model.visible)
    }

    @Test
    fun refreshingTheSourceRetainsTheQueryAndDistinguishesEmptyResults() {
        val model = ContentPickerSearch<Entry> { it.name }
        model.replace(listOf(Entry(1, "Jazz")), "missing")
        assertTrue(model.hasItems)
        assertTrue(model.visible.isEmpty())
        model.replace(listOf(Entry(2, "Missing playlist")), "missing")
        assertEquals(listOf(2), model.visible.map { it.id })
        model.replace(emptyList(), "missing")
        assertTrue(model.visible.isEmpty())
    }
}
