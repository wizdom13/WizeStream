/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import io.reactivex.rxjava3.observers.TestObserver
import java.time.OffsetDateTime
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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
    fun disposedSelectionStopsVisitingRowsAndDoesNotEmitAnIndex() {
        val observer = TestObserver<HistorySelectionIndex>()
        var visited = 0
        var closed = false
        readCancellableHistoryIndex(criteria("match"), "TITLE") { accept ->
            try {
                repeat(67_000) { index ->
                    visited++
                    if (index == 5) observer.dispose()
                    accept(row(index.toLong(), "match", 0))
                }
            } finally {
                closed = true
            }
        }.subscribe(observer)

        assertEquals(6, visited)
        assertTrue(closed)
        observer.assertNoValues().assertNoErrors().assertNotComplete()
    }

    @Test
    fun activeSelectionPreservesOrderingAndReportsReadErrors() {
        val rows = listOf(row(1, "Z match", 0), row(2, "A match", 1), row(3, "Other", 2))
        readCancellableHistoryIndex(criteria("match"), "TITLE") { accept ->
            rows.forEach(accept)
        }.test().assertValue { it.windowIds(0, 100) == listOf(2L, 1L) }.assertComplete()

        val failure = IllegalStateException("fixture read failure")
        readCancellableHistoryIndex(criteria(), "TITLE") { throw failure }
            .test().assertError(failure).assertNoValues()
    }

    @Test
    fun supersededSortStopsInsideComparatorBeforeBuildingIndex() {
        val selection = HistorySelectionIndex.Accumulator(criteria(), "TITLE")
        repeat(1_000) { index ->
            selection.accept(row(index.toLong(), "Title ${1_000 - index}", 0))
        }
        val cancellation = CancellationException("fixture disposed")
        var checkpoints = 0

        val result = runCatching {
            selection.build {
                if (++checkpoints == 32) throw cancellation
            }
        }

        assertSame(cancellation, result.exceptionOrNull())
        assertEquals(32, checkpoints)
    }

    @Test
    fun activeSortChecksCancellationWithoutChangingTieOrder() {
        val selection = HistorySelectionIndex.Accumulator(criteria(), "TITLE")
        selection.accept(row(1, "Same", 0))
        selection.accept(row(2, "Alpha", 1))
        selection.accept(row(3, "same", 0))
        var checkpoints = 0

        val result = selection.build { checkpoints++ }

        assertEquals(listOf(2L, 1L, 3L), result.windowIds(0, 100))
        assertTrue(checkpoints > 2)
    }

    @Test
    fun titleKeysUseUnicodeAndRetainLatestAccessTieBreaking() {
        val rows = listOf(row(1, "ÄLTER", 0), row(2, "Alpha", 1), row(3, "älter", 2))
        val result = HistorySelectionIndex.build(rows, criteria(), "TITLE")
        assertEquals(listOf(2L, 1L, 3L), result.windowIds(0, 100))
    }
}
