/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed.service

import java.io.IOException
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.channel.ChannelTabInfo
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeChannelTabLinkHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/** Read at most the first page of each selected tab without following continuations or fetching individual videos. */
internal object ScheduledLiveFeedSupplement {
    private val canonicalChannel = Regex("https://(?:www\\.|m\\.)?youtube\\.com/channel/(UC[A-Za-z0-9_-]{22})/?")
    private const val MAX_ITEMS = 100

    // A feed can advertise a handle while the subscription still has the canonical ID.
    fun channelUrl(feed: String, subscription: String): String = when {
        canonicalChannel.matches(feed) -> feed
        canonicalChannel.matches(subscription) -> subscription
        else -> feed
    }

    fun requestedTabs(
        serviceId: Int,
        mode: Int,
        showUpcoming: Boolean,
        enabledTabs: Set<String>,
        fromFeedScreen: Boolean,
        hasCachedLive: () -> Boolean = { false }
    ): Set<String> {
        if (serviceId != SubscriptionEntity.YOUTUBE_SERVICE_ID ||
            mode != SubscriptionEntity.YOUTUBE_MODE_REGULAR
        ) {
            return emptySet()
        }
        if (!showUpcoming) {
            // Live-only filters hide scheduled items but still need authoritative replay
            // metadata. Only refresh the streams tab for channels with a live membership.
            return if (fromFeedScreen && ChannelTabs.LIVESTREAMS in enabledTabs && hasCachedLive()) {
                setOf(ChannelTabs.LIVESTREAMS)
            } else {
                emptySet()
            }
        }
        return buildSet {
            if (ChannelTabs.LIVESTREAMS in enabledTabs) add(ChannelTabs.LIVESTREAMS)
            // Keep background RSS polling at its existing request budget.
            if (fromFeedScreen && ChannelTabs.VIDEOS in enabledTabs) add(ChannelTabs.VIDEOS)
        }
    }

    fun load(
        rss: List<StreamInfoItem>,
        channelUrl: String,
        stillEligible: () -> Boolean,
        errors: MutableList<Throwable>,
        tabs: Set<String> = setOf(ChannelTabs.LIVESTREAMS),
        fetch: (ListLinkHandler) -> ChannelTabInfo
    ): List<StreamInfoItem> {
        if (!stillEligible()) return rss
        // RSS already gives the canonical channel ID. Avoid an extra handle-resolution or
        // channel discovery request and never build an arbitrary URL from provider data.
        val id = canonicalChannel.matchEntire(channelUrl)?.groupValues?.get(1) ?: return rss
        var result = rss
        for (tab in tabs) {
            val path = when (tab) {
                ChannelTabs.LIVESTREAMS -> "streams"
                ChannelTabs.VIDEOS -> "videos"
                else -> continue
            }
            if (!stillEligible()) return rss
            try {
                val handler = YoutubeChannelTabLinkHandlerFactory.getInstance()
                    .fromUrl("https://www.youtube.com/channel/$id/$path")
                val page = fetch(handler)
                if (!stillEligible()) return rss
                page.errors.forEach { errors += IOException("Partial YouTube $path refresh", it) }
                val items = page.relatedItems.filterIsInstance<StreamInfoItem>().take(MAX_ITEMS)
                result = if (tab == ChannelTabs.VIDEOS) {
                    // Premieres can appear only on Videos. Never import unrelated uploads or
                    // let a stale premiere overwrite an active or completed broadcast.
                    val premieres = items.filter {
                        it.serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID &&
                            it.streamType == StreamType.VIDEO_STREAM && it.upcomingStatus == true
                    }
                    if (premieres.isEmpty()) result else FeedFetchPolicy.preferSchedules(result + premieres)
                } else {
                    merge(result, items)
                }
            } catch (error: Exception) {
                if (!stillEligible()) return rss
                errors += IOException("Could not supplement YouTube RSS with $path", error)
            }
        }
        return result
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
