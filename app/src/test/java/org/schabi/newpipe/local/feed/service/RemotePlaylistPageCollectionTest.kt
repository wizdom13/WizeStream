/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed.service

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.PageContinuationIdentity

class RemotePlaylistPageCollectionTest {
    private fun collect(
        current: () -> Boolean = { true },
        maxPages: Int = 5,
        maxItems: Int = 500,
        fetchNext: (Int) -> RemotePlaylistRefreshPage<String, Int>
    ) = collectRemotePlaylistPages(
        initial = RemotePlaylistRefreshPage(listOf("first"), 1),
        maxPages = maxPages,
        maxItems = maxItems,
        current = current,
        identity = { it.takeIf(String::isNotBlank) },
        valid = { it > 0 },
        fetchNext = fetchNext
    )

    @Test
    fun retiredInitialPageDoesNotRetainResultsOrDiagnostics() {
        val result = collectRemotePlaylistPages(
            initial = RemotePlaylistRefreshPage(listOf("retired"), 1, listOf(IOException("retired"))),
            maxPages = 5,
            maxItems = 500,
            current = { false },
            identity = { it },
            valid = { it > 0 },
            fetchNext = { throw AssertionError("No continuation expected") }
        )
        assertTrue(result.items.isEmpty())
        assertTrue(result.errors.isEmpty())
        assertFalse(result.complete)
    }

    @Test
    fun errorDeliveryStopsWhenTheRefreshOwnerRetires() {
        val errors = listOf(IOException("first"), IOException("second"))
        val reported = mutableListOf<Throwable>()
        var current = false
        reportCurrentPlaylistErrors(errors, { current }, reported::add)
        assertTrue(reported.isEmpty())

        current = true
        reportCurrentPlaylistErrors(errors, { current }) {
            reported.add(it)
            current = false
        }
        assertEquals(listOf(errors.first()), reported)
    }

    @Test
    fun failedContinuationKeepsEarlierPagesWithoutCompleting() {
        val failure = IOException("continuation failed")
        val result = collect { token ->
            if (token == 1) {
                RemotePlaylistRefreshPage(listOf("first", "second"), 2)
            } else {
                throw failure
            }
        }

        assertEquals(listOf("first", "second"), result.items)
        assertEquals(listOf(failure), result.errors)
        assertFalse(result.complete)
    }

    @Test
    fun unreadableFirstPageCannotClearCachedMembershipButEmptyPlaylistsCan() {
        fun snapshot(rows: List<String>) = collectRemotePlaylistPages(
            initial = RemotePlaylistRefreshPage<String, Int>(rows, null),
            maxPages = 5,
            maxItems = 500,
            current = { true },
            identity = { it.takeIf(String::isNotBlank) },
            valid = { it > 0 },
            fetchNext = { throw AssertionError("No continuation expected") }
        )

        val unreadable = snapshot(listOf("", " "))
        assertTrue(unreadable.items.isEmpty())
        assertFalse(unreadable.complete)
        assertTrue(unreadable.errors.single() is IOException)
        assertTrue(snapshot(emptyList()).complete)
    }

    @Test
    fun unreadableMiddlePageKeepsUsableRowsWithoutPruning() {
        val result = collect { token ->
            if (token == 1) {
                RemotePlaylistRefreshPage(listOf(" "), 2)
            } else {
                RemotePlaylistRefreshPage(listOf("second"), null)
            }
        }
        assertEquals(listOf("first", "second"), result.items)
        assertFalse(result.complete)
        assertTrue(result.errors.single() is IOException)
        assertTrue(collect { RemotePlaylistRefreshPage(listOf("first"), null) }.complete)
    }

    @Test
    fun exhaustedContinuationCompletesDeduplicatedSnapshot() {
        val result = collect {
            RemotePlaylistRefreshPage(listOf("first", "", "second"), null)
        }

        assertEquals(listOf("first", "second"), result.items)
        assertTrue(result.errors.isEmpty())
        assertTrue(result.complete)
    }

    @Test
    fun profileRetirementDiscardsLatePageAndPreventsCompletion() {
        var active = true
        val result = collect(current = { active }) {
            active = false
            RemotePlaylistRefreshPage(listOf("late"), null)
        }

        assertEquals(listOf("first"), result.items)
        assertTrue(result.errors.isEmpty())
        assertFalse(result.complete)
    }

    @Test
    fun cappedPageCountDoesNotCompleteSnapshot() {
        var calls = 0
        val result = collect(maxPages = 2) {
            calls++
            RemotePlaylistRefreshPage(listOf("second"), 2)
        }

        assertEquals(1, calls)
        assertEquals(listOf("first", "second"), result.items)
        assertFalse(result.complete)
    }

    @Test
    fun cappedItemCountDoesNotCompleteSnapshot() {
        val result = collect(maxItems = 2) {
            RemotePlaylistRefreshPage(listOf("second", "third"), null)
        }

        assertEquals(listOf("first", "second"), result.items)
        assertFalse(result.complete)
    }

    @Test
    fun exactlyFullFinalPageCompletesWithoutOmittingDistinctItems() {
        val result = collect(maxItems = 2) {
            RemotePlaylistRefreshPage(listOf("second", "first", "", "second"), null)
        }

        assertEquals(listOf("first", "second"), result.items)
        assertTrue(result.complete)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun exactlyFullPageWithContinuationRemainsIncomplete() {
        var calls = 0
        val result = collect(maxItems = 2) {
            calls++
            RemotePlaylistRefreshPage(listOf("second"), 2)
        }

        assertEquals(1, calls)
        assertEquals(listOf("first", "second"), result.items)
        assertFalse(result.complete)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun initialPageAtItemLimitCompletesOnlyWithoutOmittedItems() {
        fun initial(items: List<String>) = collectRemotePlaylistPages(
            initial = RemotePlaylistRefreshPage<String, Int>(items, null),
            maxPages = 5,
            maxItems = 2,
            current = { true },
            identity = { it.takeIf(String::isNotBlank) },
            valid = { it > 0 },
            fetchNext = { throw AssertionError("No continuation expected") }
        )

        assertTrue(initial(listOf("first", "second", "first")).complete)
        val truncated = initial(listOf("first", "second", "third"))
        assertEquals(listOf("first", "second"), truncated.items)
        assertFalse(truncated.complete)
    }

    @Test
    fun repeatedContinuationRetainsFetchedItemsAndDoesNotMarkRefreshComplete() {
        val calls = mutableListOf<Int>()
        val result = collect {
            calls.add(it)
            RemotePlaylistRefreshPage(listOf("item-$it"), if (it == 1) 2 else 1)
        }

        assertEquals(listOf(1, 2), calls)
        assertEquals(listOf("first", "item-1", "item-2"), result.items)
        assertEquals("Playlist continuation repeated", result.errors.single().message)
        assertFalse(result.complete)
    }

    @Test
    fun equivalentPageObjectsRepeatButDifferentRequestBodiesDoNot() {
        val endpoint = "https://example.com/playlist"
        val calls = mutableListOf<Int>()
        val result = collectRemotePlaylistPages(
            initial = RemotePlaylistRefreshPage(listOf("first"), Page(endpoint, byteArrayOf(1))),
            maxPages = 5,
            maxItems = 500,
            current = { true },
            identity = { it },
            valid = { Page.isValid(it) },
            continuationIdentity = PageContinuationIdentity::from,
            fetchNext = { page ->
                val token = page.body!!.single().toInt()
                calls.add(token)
                RemotePlaylistRefreshPage(
                    listOf("item-$token"),
                    Page(endpoint, byteArrayOf(if (token == 1) 2 else 1))
                )
            }
        )

        assertEquals(listOf(1, 2), calls)
        assertEquals(listOf("first", "item-1", "item-2"), result.items)
        assertEquals("Playlist continuation repeated", result.errors.single().message)
        assertFalse(result.complete)
    }

    @Test
    fun wrappedInterruptionIsNotTreatedAsPartialNetworkFailure() {
        val interrupted = InterruptedException("retired")
        try {
            collect { throw RuntimeException(interrupted) }
            throw AssertionError("Expected interruption")
        } catch (actual: InterruptedException) {
            assertSame(interrupted, actual)
        }
    }
}
