package org.schabi.newpipe.local.feed.service

import java.time.OffsetDateTime
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.channel.ChannelTabInfo
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.util.ChannelTabHelper

internal data class FeedChannelLoadResult(val items: List<InfoItem>, val complete: Boolean, val tabs: Set<String>)

/** Keep usable uploads when another tab or a later continuation fails. */
internal object FeedChannelTabLoader {
    fun load(
        tabs: List<ListLinkHandler>,
        fetchFirst: (ListLinkHandler) -> ChannelTabInfo,
        fetchMore: (ListLinkHandler, Page) -> InfoItemsPage<InfoItem>,
        isCancelled: () -> Boolean,
        oldestAllowedDate: OffsetDateTime,
        errors: MutableList<Throwable>,
        maximumContinuationPages: Int = FeedExtractionPlanner.MAX_FEED_CONTINUATION_PAGES_PER_TAB
    ): List<InfoItem> = loadResult(tabs, fetchFirst, fetchMore, isCancelled, oldestAllowedDate, errors, maximumContinuationPages).items

    fun loadResult(
        tabs: List<ListLinkHandler>,
        fetchFirst: (ListLinkHandler) -> ChannelTabInfo,
        fetchMore: (ListLinkHandler, Page) -> InfoItemsPage<InfoItem>,
        isCancelled: () -> Boolean,
        oldestAllowedDate: OffsetDateTime,
        errors: MutableList<Throwable>,
        maximumContinuationPages: Int = FeedExtractionPlanner.MAX_FEED_CONTINUATION_PAGES_PER_TAB,
        policy: FeedFetchPolicy = FeedFetchPolicy()
    ): FeedChannelLoadResult {
        val collected = mutableListOf<InfoItem>()
        var complete = tabs.isNotEmpty()
        val fetchedTabs = linkedSetOf<String>()
        for (tab in tabs) {
            if (isCancelled()) {
                complete = false
                break
            }
            try {
                val first = fetchFirst(tab)
                addActionableErrors(errors, first.errors)
                // Even a tolerated URL-less item means replacement cannot know all returned identities.
                if (first.errors.isNotEmpty()) complete = false
                ChannelTabHelper.getTabName(tab)?.let(fetchedTabs::add)
                collected.addAll(first.relatedItems)
                var items = first.relatedItems
                var nextPage = first.nextPage
                var pagesLoaded = 0
                while (Page.isValid(nextPage)) {
                    if (isCancelled()) {
                        complete = false
                        break
                    }
                    val streams = items.filterIsInstance<StreamInfoItem>()
                    if (streams.size == items.size && policy.reachedBoundary(streams, collected.filterIsInstance<StreamInfoItem>())) break
                    val shouldContinue = FeedExtractionPlanner.shouldLoadFeedContinuation(
                        pageItemCount = items.size,
                        sourceUploadDates = if (policy.mode == FeedFetchMode.EXISTING) streams.mapNotNull { it.uploadDate?.offsetDateTime() } else streams.mapNotNull(FeedFetchPolicy::sourceDate),
                        hasNextPage = true,
                        continuationPagesLoaded = pagesLoaded,
                        oldestAllowedDate = oldestAllowedDate,
                        maximumContinuationPages = maximumContinuationPages
                    )
                    if (!shouldContinue) {
                        val expiredPage = streams.isNotEmpty() && streams.size == items.size &&
                            streams.none(policy::isLiveOrUpcoming) &&
                            streams.all { FeedFetchPolicy.sourceDate(it)?.isBefore(oldestAllowedDate) == true }
                        // A hard page budget or unknown source ordering never authorizes cache replacement.
                        if (pagesLoaded >= maximumContinuationPages.coerceIn(0, FeedExtractionPlanner.EXTENDED_FEED_CONTINUATION_PAGES_PER_TAB) || !expiredPage) complete = false
                        break
                    }
                    val page = fetchMore(tab, nextPage ?: break)
                    addActionableErrors(errors, page.errors)
                    if (page.errors.isNotEmpty()) complete = false
                    collected.addAll(page.items)
                    items = page.items
                    nextPage = page.nextPage
                    pagesLoaded++
                }
            } catch (error: Exception) {
                errors.add(error)
                complete = false
            }
        }
        if (isCancelled()) complete = false
        val selected = if (policy.mode == FeedFetchMode.EXISTING) collected else policy.select(collected.filterIsInstance<StreamInfoItem>())
        return FeedChannelLoadResult(selected, complete, fetchedTabs)
    }

    private fun addActionableErrors(
        errors: MutableList<Throwable>,
        candidates: List<Throwable>
    ) {
        errors.addAll(candidates.filterNot(::isUrlLessItemWarning))
    }

    private fun isUrlLessItemWarning(error: Throwable): Boolean = error is ParsingException &&
        error.message == "Could not get url"
}
