// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryFilterAvailabilityTest {
    @Test
    fun hiddenWatchCriteriaDoNotHideOtherMatchesOrEraseSavedSelections() {
        val saved = StreamFilterSelection.parse("UPCOMING,WATCHED,DOWNLOADED")
        val filtered = saved.forWatchHistory(false)
        assertTrue(filtered.downloadedOnly)
        assertEquals(saved.contentFilters, filtered.contentFilters)
        assertTrue(filtered.watchFilters.isEmpty())
        assertEquals(setOf(StreamListFilter.WATCHED), saved.forWatchHistory(true).watchFilters)
    }
}
