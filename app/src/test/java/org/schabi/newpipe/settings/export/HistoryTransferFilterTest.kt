/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTransferFilterTest {
    @Test
    fun dateRangeUsesIndividualEventsAndInclusiveUtcCalendarDates() {
        val start = HistoryTransferFilter.dateBoundary("2026-12-01")!!
        val end = HistoryTransferFilter.dateBoundary("2026-12-02", inclusiveEnd = true)!!
        val filter = HistoryTransferFilter(fromEpochMillis = start, untilEpochMillis = end)
        val events = listOf(start - 1, start, end - 1, end).map { watch(it) }
        val archive = HistoryArchive(watches = events, searches = events.map { ArchivedSearch(0, "query", it.timestamp) })
        val selected = filter.apply(archive)
        assertEquals(listOf(start, end - 1), selected.watches.map { it.timestamp })
        assertEquals(listOf(start, end - 1), selected.searches.map { it.timestamp })
        assertEquals(filter, HistoryTransferFilter.decode(filter.encode()))
        assertEquals(null, HistoryTransferFilter.dateBoundary("  "))
        assertThrows(RuntimeException::class.java) { HistoryTransferFilter.dateBoundary("2026-02-30") }
        assertThrows(IllegalArgumentException::class.java) { filter.copy(untilEpochMillis = start).validate() }
    }

    @Test
    fun onlyExactSavedCategoriesMatchAndUnknownPolicyIsExplicit() {
        val unknown = watch(1).copy(title = "Music podcast course", contentCategory = null)
        val course = watch(2).copy(contentCategory = "COURSES")
        val track = watch(3).copy(contentCategory = "TRACKS")
        val archive = HistoryArchive(watches = listOf(unknown, course, track))
        val filter = HistoryTransferFilter(categories = setOf("COURSES"), includeUnknownCategory = false)
        assertEquals(listOf(course), filter.apply(archive).watches)
        assertEquals(listOf(unknown, course), filter.copy(includeUnknownCategory = true).apply(archive).watches)
        assertTrue(filter.matchesBeforeCategory(unknown))
        assertFalse(filter.matches(unknown))
        assertThrows(IllegalArgumentException::class.java) { filter.copy(categories = setOf("MUSIC")).validate() }
    }

    @Test
    fun serviceAndSourceFiltersDoNotInventMediaCategoriesForSearches() {
        val remote = watch(1)
        val local = watch(2).copy(serviceId = -1, sourceType = "LOCAL")
        val archive = HistoryArchive(
            watches = listOf(remote, local),
            searches = listOf(ArchivedSearch(0, "local music course", 1), ArchivedSearch(1, "other service", 1))
        )
        val filter = HistoryTransferFilter(serviceId = 0, sourceTypes = setOf("LOCAL"), categories = emptySet(), includeUnknownCategory = false)
        assertTrue(filter.apply(archive).watches.isEmpty())
        assertEquals(listOf(archive.searches.first()), filter.apply(archive).searches)
        assertEquals(listOf(local), filter.copy(serviceId = null, includeUnknownCategory = true).apply(archive).watches)
        assertTrue(filter.copy(watches = false).apply(archive).watches.isEmpty())
        assertTrue(filter.copy(searches = false).apply(archive).searches.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { filter.copy(watches = false, searches = false).validate() }
    }

    private fun watch(time: Long) = ArchivedWatch(0, "https://example.com/video", "Title", "VIDEO_STREAM", 120, "Uploader", time, 1)
}
