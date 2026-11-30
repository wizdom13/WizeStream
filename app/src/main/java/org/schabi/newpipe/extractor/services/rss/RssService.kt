/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import java.io.InputStream
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelExtractor
import org.schabi.newpipe.extractor.channel.ChannelTabExtractor
import org.schabi.newpipe.extractor.comments.CommentsExtractor
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException
import org.schabi.newpipe.extractor.feed.FeedExtractor
import org.schabi.newpipe.extractor.kiosk.KioskList
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.LinkHandler
import org.schabi.newpipe.extractor.linkhandler.LinkHandlerFactory
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandlerFactory
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandlerFactory
import org.schabi.newpipe.extractor.playlist.PlaylistExtractor
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.search.filter.FilterItem
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.subscription.SubscriptionExtractor
import org.schabi.newpipe.extractor.subscription.SubscriptionItem
import org.schabi.newpipe.extractor.suggestion.SuggestionExtractor

class RssService(id: Int) : StreamingService(id, "Podcasts", listOf(ServiceInfo.MediaCapability.AUDIO, ServiceInfo.MediaCapability.VIDEO)) {
    override fun getBaseUrl(): String = RssLinks.BASE_URL

    override fun getInfoCacheExpirationMillis(): Long = 5 * 60 * 1000L

    override fun getStreamLHFactory(): LinkHandlerFactory = RssStreamLinkHandlerFactory

    override fun getChannelLHFactory(): ListLinkHandlerFactory = RssChannelLinkHandlerFactory

    override fun getChannelTabLHFactory(): ListLinkHandlerFactory = RssChannelTabLinkHandlerFactory

    override fun getPlaylistLHFactory(): ListLinkHandlerFactory? = null

    override fun getSearchQHFactory(): SearchQueryHandlerFactory? = null

    override fun getCommentsLHFactory(): ListLinkHandlerFactory? = null

    override fun getSearchExtractor(queryHandler: SearchQueryHandler): SearchExtractor = throw ContentNotSupportedException("Add a podcast using its RSS feed URL")

    override fun getSearchExtractor(query: String): SearchExtractor = throw ContentNotSupportedException("Add a podcast using its RSS feed URL")

    override fun getSearchExtractor(query: String, contentFilter: List<FilterItem>?, sortFilter: List<FilterItem>?): SearchExtractor = throw ContentNotSupportedException("Add a podcast using its RSS feed URL")

    override fun getSuggestionExtractor(): SuggestionExtractor? = null

    override fun getKioskList(): KioskList = KioskList(this)

    override fun getChannelExtractor(linkHandler: ListLinkHandler): ChannelExtractor = RssChannelExtractor(this, linkHandler)

    override fun getChannelTabExtractor(linkHandler: ListLinkHandler): ChannelTabExtractor = RssChannelTabExtractor(this, linkHandler)

    override fun getStreamExtractor(linkHandler: LinkHandler): StreamExtractor = RssStreamExtractor(this, linkHandler)

    override fun getFeedExtractor(url: String): FeedExtractor = RssFeedExtractor(this, channelLHFactory.fromUrl(url))

    override fun getPlaylistExtractor(linkHandler: ListLinkHandler): PlaylistExtractor = throw ContentNotSupportedException("Podcast feeds are channels")

    override fun getCommentsExtractor(linkHandler: ListLinkHandler): CommentsExtractor = throw ContentNotSupportedException("Podcast comments are not available")

    override fun getSubscriptionExtractor(): SubscriptionExtractor = object : SubscriptionExtractor(this, listOf(SubscriptionExtractor.ContentSource.INPUT_STREAM)) {
        override fun getRelatedUrl(): String? = null

        override fun fromInputStream(contentInputStream: InputStream): List<SubscriptionItem> = RssOpml.read(contentInputStream)
            .map { SubscriptionItem(serviceId, RssLinks.channelUrl(it.feedUrl), it.title) }

        override fun fromInputStream(contentInputStream: InputStream, contentType: String): List<SubscriptionItem> = fromInputStream(contentInputStream)
    }
}

internal object RssChannelLinkHandlerFactory : ListLinkHandlerFactory() {
    override fun getId(url: String): String = RssLinks.feedUrl(url)

    override fun getUrl(id: String, contentFilter: List<FilterItem>?, sortFilter: List<FilterItem>?): String = RssLinks.channelUrl(id)

    override fun onAcceptUrl(url: String): Boolean = RssLinks.isChannelUrl(url)
}

internal object RssChannelTabLinkHandlerFactory : ListLinkHandlerFactory() {
    val PODCASTS = FilterItem(0, ChannelTabs.PODCASTS)

    override fun getId(url: String): String = RssLinks.feedUrl(url)

    override fun getUrl(id: String, contentFilter: List<FilterItem>?, sortFilter: List<FilterItem>?): String {
        require(contentFilter.isNullOrEmpty() || (contentFilter.size == 1 && contentFilter[0].name == ChannelTabs.PODCASTS)) { "Unsupported podcast tab" }
        require(sortFilter.isNullOrEmpty()) { "Podcast sorting is not supported by the feed" }
        return RssLinks.tabUrl(id, ChannelTabs.PODCASTS)
    }

    override fun onAcceptUrl(url: String): Boolean = RssLinks.isChannelUrl(url) && runCatching { RssLinks.tab(url) in setOf(null, ChannelTabs.PODCASTS) }.getOrDefault(false)

    override fun fromUrl(url: String, baseUrl: String): ListLinkHandler = podcasts(super.fromUrl(url, baseUrl))

    override fun fromId(id: String): ListLinkHandler = podcasts(super.fromId(id))

    override fun fromId(id: String, baseUrl: String): ListLinkHandler = podcasts(super.fromId(id, baseUrl))

    private fun podcasts(handler: ListLinkHandler): ListLinkHandler = ListLinkHandler(handler.originalUrl, handler.url, handler.id, listOf(PODCASTS), emptyList())
}

internal object RssStreamLinkHandlerFactory : LinkHandlerFactory() {
    override fun getId(url: String): String = canonical(url)

    override fun getUrl(id: String): String = canonical(id)

    override fun onAcceptUrl(url: String): Boolean = RssLinks.isEpisodeUrl(url)

    private fun canonical(value: String): String = RssLinks.episodeTarget(value).let { RssLinks.episodeUrl(it.feedUrl, it.episodeId) }
}
