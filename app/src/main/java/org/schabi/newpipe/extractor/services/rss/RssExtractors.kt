/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import java.io.IOException
import java.time.OffsetDateTime
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelExtractor
import org.schabi.newpipe.extractor.channel.ChannelTabExtractor
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.feed.FeedExtractor
import org.schabi.newpipe.extractor.linkhandler.LinkHandler
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

internal object RssFeedLoader {
    fun load(downloader: Downloader, feedUrl: String, localization: Localization): RssFeed = downloader.getStreaming(
        feedUrl,
        mapOf("Accept" to listOf("application/rss+xml, application/atom+xml, application/xml, text/xml;q=0.9")),
        localization,
        30000L
    ).use { response ->
        if (response.responseCode() !in 200..299) throw IOException("Podcast feed returned HTTP ${response.responseCode()}")
        if ((response.getHeader("Content-Length")?.toLongOrNull() ?: 0) > RssLimits.DOCUMENT_BYTES) {
            throw ParsingException("Podcast feed exceeds ${RssLimits.DOCUMENT_BYTES} bytes")
        }
        RssFeedParser.parse(response.body(), feedUrl, response.latestUrl()?.takeIf { it.isNotBlank() } ?: feedUrl)
    }

    fun items(serviceId: Int, feed: RssFeed): List<StreamInfoItem> = feed.episodes.map { episode ->
        StreamInfoItem(serviceId, RssLinks.episodeUrl(feed.metadata.url, episode.id), episode.title, type(episode)).apply {
            uploaderName = feed.metadata.title
            uploaderUrl = RssLinks.channelUrl(feed.metadata.url)
            uploaderAvatarUrl = feed.metadata.imageUrl
            thumbnailUrl = episode.imageUrl ?: feed.metadata.imageUrl
            duration = episode.durationSeconds
            shortDescription = episode.description
            textualUploadDate = episode.publishedAt
            uploadDate = episode.publishedAt?.let { DateWrapper(OffsetDateTime.parse(it)) }
            viewCount = -1
        }
    }

    fun type(episode: RssEpisode): StreamType = if (episode.enclosures.any(RssMedia::isVideo)) StreamType.VIDEO_STREAM else StreamType.AUDIO_STREAM

    fun images(url: String?): List<Image> = url?.let { listOf(Image(it, -1, -1, Image.ResolutionLevel.UNKNOWN)) }.orEmpty()

    fun remember(store: RssEpisodeStore, feed: RssFeed) {
        RssEpisodeStorage.optional { store.save(feed) }
    }

    fun recall(store: RssEpisodeStore, feedUrl: String, episodeId: String): RssEpisodeSnapshot? = RssEpisodeStorage.optional { store.load(feedUrl, episodeId) }
}

internal class RssChannelExtractor(service: StreamingService, handler: ListLinkHandler) : ChannelExtractor(service, handler) {
    private val feedUrl = RssLinks.feedUrl(handler.url)
    private lateinit var feed: RssFeed

    override fun onFetchPage(downloader: Downloader) {
        val store = RssEpisodeStorage.capture()
        feed = RssFeedLoader.load(downloader, feedUrl, extractorLocalization)
        RssFeedLoader.remember(store, feed)
    }

    override fun getName(): String = feed.metadata.title

    override fun getDescription(): String = feed.metadata.description

    override fun getSubscriberCount(): Long = UNKNOWN_SUBSCRIBER_COUNT

    override fun getAvatars(): List<Image> = RssFeedLoader.images(feed.metadata.imageUrl)

    override fun getBanners(): List<Image> = emptyList()

    override fun getFeedUrl(): String = feedUrl

    override fun getInitialPage(): InfoItemsPage<StreamInfoItem> = InfoItemsPage(RssFeedLoader.items(serviceId, feed), null, emptyList())

    override fun getTabs(): List<ListLinkHandler> = listOf(RssChannelTabLinkHandlerFactory.fromQuery(feedUrl, listOf(RssChannelTabLinkHandlerFactory.PODCASTS), emptyList()))
}

internal class RssChannelTabExtractor(service: StreamingService, handler: ListLinkHandler) : ChannelTabExtractor(service, handler) {
    private val feedUrl = RssLinks.feedUrl(handler.url)
    private lateinit var feed: RssFeed

    override fun onFetchPage(downloader: Downloader) {
        val store = RssEpisodeStorage.capture()
        feed = RssFeedLoader.load(downloader, feedUrl, extractorLocalization)
        RssFeedLoader.remember(store, feed)
    }

    override fun getInitialPage(): InfoItemsPage<InfoItem> = InfoItemsPage(RssFeedLoader.items(serviceId, feed), null, emptyList())

    override fun getPage(page: Page?): InfoItemsPage<InfoItem> = InfoItemsPage.emptyPage()
}

internal class RssFeedExtractor(service: StreamingService, handler: ListLinkHandler) : FeedExtractor(service, handler) {
    private val feedUrl = RssLinks.feedUrl(handler.url)
    private lateinit var feed: RssFeed

    override fun onFetchPage(downloader: Downloader) {
        val store = RssEpisodeStorage.capture()
        feed = RssFeedLoader.load(downloader, feedUrl, extractorLocalization)
        RssFeedLoader.remember(store, feed)
    }

    override fun getName(): String = feed.metadata.title

    override fun getInitialPage(): InfoItemsPage<StreamInfoItem> = InfoItemsPage(RssFeedLoader.items(serviceId, feed), null, emptyList())

    override fun getPage(page: Page?): InfoItemsPage<StreamInfoItem> = InfoItemsPage.emptyPage()
}

internal class RssStreamExtractor(service: StreamingService, handler: LinkHandler) : StreamExtractor(service, handler) {
    private val target = RssLinks.episodeTarget(handler.url)
    private lateinit var snapshot: RssEpisodeSnapshot
    private var relatedItems: List<StreamInfoItem> = emptyList()

    override fun onFetchPage(downloader: Downloader) {
        relatedItems = emptyList()
        val store = RssEpisodeStorage.capture()
        val previous = RssFeedLoader.recall(store, target.feedUrl, target.episodeId)?.takeIf {
            it.feed.url == target.feedUrl && it.episode.id == target.episodeId
        }
        val feed = try {
            RssFeedLoader.load(downloader, target.feedUrl, extractorLocalization)
        } catch (error: Exception) {
            if (Thread.currentThread().isInterrupted || (error !is IOException && error !is ExtractionException)) throw error
            snapshot = previous ?: throw error
            return
        }
        RssFeedLoader.remember(store, feed)
        snapshot = feed.episodes.firstOrNull { it.id == target.episodeId }?.let { RssEpisodeSnapshot(feed.metadata, it) }
            ?: previous ?: throw ContentNotAvailableException("This episode is no longer in the feed and has no saved enclosure")
        relatedItems = RssFeedLoader.items(serviceId, feed.copy(episodes = feed.episodes.filterNot { it.id == target.episodeId }))
    }

    override fun getRelatedItems(): StreamInfoItemsCollector = StreamInfoItemsCollector(serviceId).apply { addAll(relatedItems) }

    override fun getName(): String = snapshot.episode.title

    override fun getStreamType(): StreamType = RssFeedLoader.type(snapshot.episode)

    override fun getUploaderName(): String = snapshot.feed.title

    override fun getUploaderUrl(): String = RssLinks.channelUrl(target.feedUrl)

    override fun getUploaderAvatars(): List<Image> = RssFeedLoader.images(snapshot.feed.imageUrl)

    override fun getThumbnails(): List<Image> = RssFeedLoader.images(snapshot.episode.imageUrl ?: snapshot.feed.imageUrl)

    override fun getDescription(): Description = Description(snapshot.episode.description, Description.HTML)

    override fun getLength(): Long = snapshot.episode.durationSeconds

    override fun getAgeLimit(): Int = if (snapshot.episode.explicit) 18 else NO_AGE_LIMIT

    override fun getTextualUploadDate(): String? = snapshot.episode.publishedAt

    override fun getUploadDate(): DateWrapper? = snapshot.episode.publishedAt?.let { DateWrapper(OffsetDateTime.parse(it)) }

    override fun getAudioStreams(): List<AudioStream> = snapshot.episode.enclosures.filterNot(RssMedia::isVideo).mapIndexed { index, enclosure ->
        AudioStream.Builder().setId("enclosure-audio-$index").setContent(enclosure.url, true)
            .setMediaFormat(RssMedia.format(enclosure)).setAverageBitrate(AudioStream.UNKNOWN_BITRATE).build()
    }

    override fun getVideoStreams(): List<VideoStream> = snapshot.episode.enclosures.filter(RssMedia::isVideo).mapIndexed { index, enclosure ->
        VideoStream.Builder().setId("enclosure-video-$index").setContent(enclosure.url, true)
            .setMediaFormat(RssMedia.format(enclosure)).setIsVideoOnly(false).setResolution(VideoStream.RESOLUTION_UNKNOWN).build()
    }

    override fun getVideoOnlyStreams(): List<VideoStream> = emptyList()
}
