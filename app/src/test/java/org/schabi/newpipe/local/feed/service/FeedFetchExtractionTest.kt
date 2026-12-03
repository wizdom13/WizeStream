/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed.service

import java.io.IOException
import java.time.OffsetDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.channel.ChannelTabInfo
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.search.filter.FilterItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class FeedFetchExtractionTest {
    private val now = OffsetDateTime.parse("2026-11-01T12:00:00Z")
    private val videos = tab(ChannelTabs.VIDEOS)
    private val shorts = tab(ChannelTabs.SHORTS)

    @Test
    fun calendarLimitSkipsContinuationsOnlyAfterAWholeOldPage() {
        var pages = 0
        val recent = item("recent", now)
        val old = item("old pinned", now.minusDays(20))
        val result = load(
            FeedFetchMode.TODAY,
            first = { first(it, listOf(old, recent), Page("first continuation")) },
            more = { _, _ ->
                pages++
                InfoItemsPage(listOf<InfoItem>(item("yesterday", now.minusDays(1))), Page("unused continuation"), emptyList())
            }
        )
        assertEquals(1, pages)
        assertEquals(listOf(recent), result.items)
        assertTrue(result.complete)
    }

    @Test
    fun latestCountsUniqueItemsAcrossSelectedTabsAndReducesContinuationRequests() {
        val recent = (1..5).map { item("upload $it", now.minusHours(it.toLong())) }
        val newerShort = item("short", now)
        val visited = mutableListOf<String>()
        var pages = 0
        val result = load(
            FeedFetchMode.LATEST_5,
            tabs = listOf(videos, shorts),
            first = {
                visited += it.id
                if (it == videos) first(it, recent + recent.first(), Page("older")) else first(it, listOf(newerShort, recent.first()))
            },
            more = { _, _ ->
                pages++
                InfoItemsPage(listOf<InfoItem>(item("old", now.minusDays(1))), Page("unneeded"), emptyList())
            }
        )
        assertEquals(listOf(ChannelTabs.VIDEOS, ChannelTabs.SHORTS), visited)
        assertEquals(1, pages)
        assertEquals(listOf(newerShort) + recent.take(4), result.items)
        assertTrue(result.complete)
        assertEquals(setOf(ChannelTabs.VIDEOS, ChannelTabs.SHORTS), result.tabs)
    }

    @Test
    fun exhaustedBudgetRetainsResultsButCannotAuthorizeReplacement() {
        var pages = 0
        val result = load(
            FeedFetchMode.TODAY,
            first = { first(it, listOf(item("first", now)), Page("next")) },
            more = { _, _ ->
                pages++
                InfoItemsPage(listOf<InfoItem>(item("continuation $pages", now)), Page("more"), emptyList())
            },
            maximum = 2
        )
        assertEquals(2, pages)
        assertEquals(3, result.items.size)
        assertFalse(result.complete)
    }

    @Test
    fun undatedContinuationCannotCertifyCompletenessButUndatedFinalPageCan() {
        val unknown = item("unknown", null)
        val incomplete = load(FeedFetchMode.TODAY, first = { first(it, listOf(unknown), Page("unknown continuation")) })
        assertEquals(listOf(unknown), incomplete.items)
        assertFalse(incomplete.complete)
        val complete = load(FeedFetchMode.TODAY, first = { first(it, listOf(unknown)) })
        assertTrue(complete.complete)
    }

    @Test
    fun toleratedMalformedItemStillPreventsDestructiveReplacement() {
        val errors = mutableListOf<Throwable>()
        val result = load(
            FeedFetchMode.WEEK,
            first = { first(it, listOf(item("usable", now))).apply { addError(ParsingException("Could not get url")) } },
            errors = errors
        )
        assertEquals(1, result.items.size)
        assertTrue(errors.isEmpty())
        assertFalse(result.complete)
    }

    @Test
    fun failedTabAndCancellationKeepUsableItemsWithoutCompleteness() {
        val errors = mutableListOf<Throwable>()
        val failed = load(
            FeedFetchMode.TODAY,
            tabs = listOf(videos, shorts),
            first = { if (it == videos) first(it, listOf(item("usable", now))) else throw IOException("offline") },
            errors = errors
        )
        assertEquals(1, failed.items.size)
        assertEquals(1, errors.size)
        assertFalse(failed.complete)
        var cancelled = false
        val result = load(
            FeedFetchMode.TODAY,
            first = { first(it, listOf(item("usable", now))).also { cancelled = true } },
            cancelled = { cancelled }
        )
        assertEquals(1, result.items.size)
        assertFalse(result.complete)
    }

    @Test
    fun emptyIntermediatePageCanContinueAndNoSelectedTabsCannotReplaceAnything() {
        var pages = 0
        val result = load(
            FeedFetchMode.TODAY,
            first = { first(it, emptyList(), Page("uploads")) },
            more = { _, _ ->
                pages++
                InfoItemsPage(listOf<InfoItem>(item("upload", now)), null, emptyList())
            }
        )
        assertEquals(1, pages)
        assertEquals(1, result.items.size)
        assertTrue(result.complete)
        assertFalse(load(FeedFetchMode.TODAY, tabs = emptyList(), first = { error("No selected tab") }).complete)
    }

    private fun load(
        mode: FeedFetchMode,
        tabs: List<ListLinkHandler> = listOf(videos),
        first: (ListLinkHandler) -> ChannelTabInfo,
        more: (ListLinkHandler, Page) -> InfoItemsPage<InfoItem> = { _, _ -> error("Unexpected continuation") },
        maximum: Int = FeedExtractionPlanner.MAX_FEED_CONTINUATION_PAGES_PER_TAB,
        errors: MutableList<Throwable> = mutableListOf(),
        cancelled: () -> Boolean = { false }
    ) = FeedChannelTabLoader.loadResult(tabs, first, more, cancelled, now.minusWeeks(13), errors, maximum, FeedFetchPolicy(mode, now, ZoneOffset.UTC))

    private fun tab(name: String) = ListLinkHandler(name, name, name, listOf(FilterItem(0, name)), emptyList())

    private fun item(id: String, date: OffsetDateTime?) = StreamInfoItem(0, id, id, StreamType.VIDEO_STREAM).apply {
        uploadDate = date?.let(::DateWrapper)
    }

    private fun first(tab: ListLinkHandler, items: List<StreamInfoItem>, page: Page? = null) = ChannelTabInfo(0, tab).apply {
        relatedItems = items
        nextPage = page
    }
}
