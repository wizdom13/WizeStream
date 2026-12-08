/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.database.history.model.HistoryIndexRow
import org.schabi.newpipe.extractor.stream.StreamType

class HistorySelectionAllocationTest {
    private fun row(id: Long, title: String, day: Int) = HistoryIndexRow(
        streamId = id,
        latestAccessDate = OffsetDateTime.parse("2026-12-07T00:00:00Z").minusDays(day.toLong()),
        watchCount = 1,
        progressMillis = 0,
        title = title,
        uploader = "Channel",
        serviceId = 0,
        url = "https://example.test/$id",
        streamType = StreamType.VIDEO_STREAM,
        duration = 100,
        uploadDate = null,
        shortFormContent = false,
        upcomingStatus = null,
        contentCategory = null
    )

    private fun criteria(query: String = "") = HistorySelectionCriteria("", query, Long.MIN_VALUE, Long.MAX_VALUE)

    @Test
    fun chronologicalSelectionRetainsOrderAndHandlesEmptyMatches() {
        val rows = listOf(row(1, "ÄLTER", 0), row(2, "Different", 1), row(3, "älter", 2))
        val result = HistorySelectionIndex.build(rows, criteria("älter"), "LAST_PLAYED")
        assertEquals(listOf(1L, 3L), result.windowIds(0, 100))
        assertEquals(0, HistorySelectionIndex.build(rows, criteria("missing"), "LAST_PLAYED").size)
    }

    @Test
    fun titleKeysUseUnicodeAndRetainLatestAccessTieBreaking() {
        val rows = listOf(row(1, "ÄLTER", 0), row(2, "Alpha", 1), row(3, "älter", 2))
        val result = HistorySelectionIndex.build(rows, criteria(), "TITLE")
        assertEquals(listOf(2L, 1L, 3L), result.windowIds(0, 100))
    }
}
