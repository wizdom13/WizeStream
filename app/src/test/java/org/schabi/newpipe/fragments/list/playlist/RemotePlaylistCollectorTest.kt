/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.list.playlist

import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.subjects.SingleSubject
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.playlist.PlaylistInfo.PlaylistType
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class RemotePlaylistCollectorTest {
    @Test
    fun collectsTwoThousandSongsInSourceOrderIncludingRepeatedOccurrencesAcrossPages() {
        val expected = (0 until 2000).map { song(if (it == 100) 99 else it) }
        val requests = mutableListOf<Int>()
        val result = RemotePlaylistCollector.collect(PlaylistType.NORMAL, expected.take(100), continuation(100)) { page ->
            val start = String(requireNotNull(page.body), Charsets.UTF_8).toInt()
            requests.add(start)
            Single.just(InfoItemsPage(expected.subList(start, start + 100), if (start < 1900) continuation(start + 100) else null, emptyList()))
        }.blockingGet()

        assertEquals(expected, result)
        assertEquals((100..1900 step 100).toList(), requests)
        assertEquals(result[99].url, result[100].url)
    }

    @Test
    fun emptyContinuationAndItemWarningsDoNotEndAnOtherwiseSuccessfulCollection() {
        val first = song(1)
        val last = song(2)
        val requests = mutableListOf<String>()
        val result = RemotePlaylistCollector.collect(PlaylistType.NORMAL, listOf(first), Page("https://example.org/empty")) { page ->
            requests.add(page.url)
            val warning = IOException("One item has unavailable optional metadata")
            Single.just(
                if (requests.size == 1) {
                    InfoItemsPage(emptyList(), Page("https://example.org/final"), listOf(warning))
                } else {
                    InfoItemsPage(listOf(last), null, listOf(warning))
                }
            )
        }.blockingGet()
        assertEquals(listOf(first, last), result)
        assertEquals(listOf("https://example.org/empty", "https://example.org/final"), requests)
    }

    @Test
    fun everyPageTransportFieldParticipatesInCycleDetection() {
        val pages = listOf(
            Page("https://example.org/page", "a", listOf("x"), mapOf("session" to "1"), byteArrayOf(1)),
            Page("https://example.org/page", "b", listOf("x"), mapOf("session" to "1"), byteArrayOf(1)),
            Page("https://example.org/page", "b", listOf("y"), mapOf("session" to "1"), byteArrayOf(1)),
            Page("https://example.org/page", "b", listOf("y"), mapOf("session" to "2"), byteArrayOf(1)),
            Page("https://example.org/page", "b", listOf("y"), mapOf("session" to "2"), byteArrayOf(2)),
            Page("https://example.org/other", "b", listOf("y"), mapOf("session" to "2"), byteArrayOf(2))
        )
        var requested = 0
        val result = RemotePlaylistCollector.collect(PlaylistType.NORMAL, emptyList(), pages.first()) { page ->
            assertTrue(page === pages[requested])
            requested++
            Single.just(InfoItemsPage(listOf(song(requested)), pages.getOrNull(requested), emptyList()))
        }.blockingGet()
        assertEquals(pages.size, requested)
        assertEquals((1..pages.size).map { "Song $it" }, result.map { it.name })
    }

    @Test
    fun repeatedTransportFailsInsteadOfReturningATruncatedOrInfiniteResult() {
        var requests = 0
        RemotePlaylistCollector.collect(PlaylistType.NORMAL, listOf(song(0)), continuation(100)) {
            requests++
            Single.just(InfoItemsPage(listOf(song(1)), continuation(100), emptyList()))
        }.test().assertError(IOException::class.java).assertNoValues()
        assertEquals(1, requests)
    }

    @Test
    fun laterRequestFailureDoesNotExposeTheAlreadyCollectedPrefix() {
        val failure = IOException("Continuation unavailable")
        val pending = SingleSubject.create<InfoItemsPage<StreamInfoItem>>()
        val result = RemotePlaylistCollector.collect(PlaylistType.NORMAL, listOf(song(0)), continuation(1)) { page ->
            if (String(requireNotNull(page.body), Charsets.UTF_8) == "1") {
                Single.just(InfoItemsPage(listOf(song(1)), continuation(2), emptyList()))
            } else {
                pending
            }
        }.test()
        result.assertNoValues().assertNotComplete()
        pending.onError(failure)
        result.assertError(failure).assertNoValues()
    }

    @Test
    fun mixesUnknownTypesAndExhaustedPlaylistsKeepIndependentBoundedSnapshots() {
        val source = mutableListOf(song(1), song(1))
        val results = (PlaylistType.values().filter { it != PlaylistType.NORMAL } + null).map { type ->
            RemotePlaylistCollector.collect(type, source, continuation(100)) { error("Radio must not be drained") }
        } + RemotePlaylistCollector.collect(PlaylistType.NORMAL, source, null) { error("No next page") }
        val expected = source.toList()
        source.clear()
        results.forEach { result ->
            val collected = result.blockingGet()
            assertEquals(expected, collected)
            assertNotSame(source, collected)
        }
    }

    @Test
    fun disposalUnsubscribesTheCurrentRequestAndPreventsFurtherRequestsOrResults() {
        val pending = SingleSubject.create<InfoItemsPage<StreamInfoItem>>()
        var requests = 0
        val result = RemotePlaylistCollector.collect(PlaylistType.NORMAL, listOf(song(0)), continuation(1)) {
            requests++
            pending
        }.test()
        assertTrue(pending.hasObservers())
        result.dispose()
        assertFalse(pending.hasObservers())
        pending.onSuccess(InfoItemsPage(listOf(song(1)), continuation(2), emptyList()))
        assertEquals(1, requests)
        result.assertNoValues().assertNotComplete()
    }

    private fun continuation(offset: Int) = Page("https://www.youtube.com/youtubei/v1/browse", offset.toString().toByteArray())

    private fun song(index: Int) = StreamInfoItem(0, "https://www.youtube.com/watch?v=song$index", "Song $index", StreamType.AUDIO_STREAM)
}
