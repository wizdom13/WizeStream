/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed.service

import java.io.IOException
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.channel.ChannelTabInfo
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeChannelTabLinkHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/** One logical Live-tab page supplements RSS; never crawl all videos or hydrate individual streams. */
internal object ScheduledLiveFeedSupplement {
    private val canonicalChannel = Regex("https://(?:www\\.|m\\.)?youtube\\.com/channel/(UC[A-Za-z0-9_-]{22})/?")
    private const val MAX_ITEMS = 100

    // A feed can advertise a handle while the subscription still has the canonical ID.
    fun channelUrl(feed: String, subscription: String): String = when {
        canonicalChannel.matches(feed) -> feed
        canonicalChannel.matches(subscription) -> subscription
        else -> feed
    }

    fun enabled(serviceId: Int, mode: Int, showUpcoming: Boolean, liveTabEnabled: Boolean): Boolean = serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID &&
        mode == SubscriptionEntity.YOUTUBE_MODE_REGULAR && showUpcoming && liveTabEnabled

    fun load(
        rss: List<StreamInfoItem>,
        channelUrl: String,
        stillEligible: () -> Boolean,
        errors: MutableList<Throwable>,
        fetch: (ListLinkHandler) -> ChannelTabInfo
    ): List<StreamInfoItem> {
        if (!stillEligible()) return rss
        // RSS already gives the canonical channel ID. Avoid an extra handle-resolution or
        // channel discovery request and never build an arbitrary URL from provider data.
        val id = canonicalChannel.matchEntire(channelUrl)?.groupValues?.get(1) ?: return rss
        return try {
            val handler = YoutubeChannelTabLinkHandlerFactory.getInstance()
                .fromUrl("https://www.youtube.com/channel/$id/streams")
            if (!stillEligible()) return rss
            val page = fetch(handler)
            if (!stillEligible()) return rss
            page.errors.forEach { error -> errors += IOException("Partial YouTube Live-tab refresh", error) }
            merge(rss, page.relatedItems.filterIsInstance<StreamInfoItem>())
        } catch (error: Exception) {
            if (stillEligible()) {
                // Do not turn an optional Live-tab failure into an unavailable subscription.
                errors += IOException("Could not supplement YouTube RSS with the Live tab", error)
            }
            rss
        }
    }

    internal fun merge(rss: List<StreamInfoItem>, livePage: List<StreamInfoItem>): List<StreamInfoItem> {
        val merged = linkedMapOf<Pair<Int, String>, StreamInfoItem>()
        rss.forEach { merged.putIfAbsent(FeedFetchPolicy.identity(it), it) }
        for (item in livePage.asSequence().filter { it.serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID }.take(MAX_ITEMS)) {
            val key = FeedFetchPolicy.identity(item)
            val existing = merged[key]
            val active = item.streamType == StreamType.LIVE_STREAM || item.streamType == StreamType.AUDIO_LIVE_STREAM
            val completed = item.streamType == StreamType.POST_LIVE_STREAM ||
                item.streamType == StreamType.POST_LIVE_AUDIO_STREAM
            if (completed) {
                // Explicit post-live metadata is stronger than a sparse RSS card, even if
                // the broadcast no longer appears in RSS. Do not reuse a scheduled start.
                item.upcomingStatus = false
                merged[key] = item
            } else if (item.upcomingStatus == true || active) {
                merged[key] = item
            } else if (existing != null && item.upcomingStatus == false &&
                (
                    existing.streamType == StreamType.LIVE_STREAM ||
                        existing.streamType == StreamType.AUDIO_LIVE_STREAM
                    )
            ) {
                // Clearing the flag alone leaves an immutable live stream type behind.
                merged[key] = item
            } else if (existing != null && item.upcomingStatus == false) {
                // A completed or ordinary duplicate can explicitly clear a stale upcoming
                // status, while the RSS item's publication date remains usable.
                existing.upcomingStatus = false
            }
        }
        return merged.values.toList()
    }
}
