/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryWindowRefreshTest {
    @Test
    fun onlyIdenticalOrderedPagesSurviveRefresh() {
        val ids = (1L..102L).toList()
        val previous = index(ids)
        assertTrue(HistoryPagedDisplay.matchesWindow(previous, index(ids, 50L), 0))
        assertTrue(HistoryPagedDisplay.matchesWindow(previous, index(ids.take(100)), 0))
        assertFalse(HistoryPagedDisplay.matchesWindow(previous, index(ids.take(100)), 100))
        assertFalse(HistoryPagedDisplay.matchesWindow(previous, index(ids.dropLast(1)), 100))
        assertFalse(HistoryPagedDisplay.matchesWindow(previous, index(ids + 103L), 100))
        assertFalse(HistoryPagedDisplay.matchesWindow(previous, index(ids.reversed()), 0))
    }

    @Test
    fun onlyUnchangedIdentityOrderAndDatesCanSkipTheAdapterReset() {
        val ids = (1L..250L).toList()
        val snapshot = index(ids)
        assertTrue(snapshot.sameRows(index(ids)))
        assertFalse(snapshot.sameRows(index(ids, 1L)))
        assertFalse(snapshot.sameRows(index(ids.reversed())))
        assertFalse(snapshot.sameRows(index(ids.dropLast(1))))
    }

    private fun index(ids: List<Long>, time: Long = 0L): HistorySelectionIndex {
        val rows = HistorySelectionIndex.ChronologicalAccumulator()
        ids.forEach { rows.accept(it, time) }
        return rows.build()
    }
}
