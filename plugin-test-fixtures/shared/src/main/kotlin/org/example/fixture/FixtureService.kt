/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.example.fixture

import com.grack.nanojson.JsonObject
import java.net.URI
import java.net.URLEncoder
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.MultiInfoItemsCollector
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelExtractor
import org.schabi.newpipe.extractor.channel.ChannelTabExtractor
import org.schabi.newpipe.extractor.comments.CommentsExtractor
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.kiosk.KioskExtractor
import org.schabi.newpipe.extractor.kiosk.KioskList
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.LinkHandler
import org.schabi.newpipe.extractor.linkhandler.LinkHandlerFactory
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandlerFactory
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandlerFactory
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.playlist.PlaylistExtractor
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.search.filter.FilterItem
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.SubtitlesStream
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.extractor.subscription.SubscriptionExtractor
import org.schabi.newpipe.extractor.suggestion.SuggestionExtractor

/** Small real extractors whose entire transport is supplied by the instrumentation downloader. */
open class FixtureService(id: Int, name: String, private val base: String) : StreamingService(id, name, listOf(ServiceInfo.MediaCapability.VIDEO)) {
    override fun getBaseUrl(): String = base

    override fun getStreamLHFactory(): LinkHandlerFactory = object : LinkHandlerFactory() {
        override fun onAcceptUrl(url: String): Boolean = URI(url).host == URI(base).host && URI(url).path.startsWith("/watch/")
        override fun getId(url: String): String = URI(url).path.substringAfterLast('/')
        override fun getUrl(id: String): String = "$base/watch/$id"
    }

    override fun getSearchQHFactory(): SearchQueryHandlerFactory = object : SearchQueryHandlerFactory() {
        override fun getUrl(query: String, contentFilter: List<FilterItem>?, sortFilter: List<FilterItem>?): String = "$base/search?q=${URLEncoder.encode(query, "UTF-8")}"
    }

    private fun listHandler(prefix: String, tab: Boolean = false): ListLinkHandlerFactory = object : ListLinkHandlerFactory() {
        override fun onAcceptUrl(url: String): Boolean = URI(url).host == URI(base).host && URI(url).path.startsWith("/$prefix/")
        override fun getId(url: String): String = URI(url).path.removePrefix("/$prefix/").substringBefore('/')
        override fun getUrl(id: String, contentFilter: List<FilterItem>?, sortFilter: List<FilterItem>?): String = "$base/$prefix/$id" + if (tab) "/videos" else ""
    }

    override fun getChannelLHFactory(): ListLinkHandlerFactory = listHandler("channel")
    override fun getChannelTabLHFactory(): ListLinkHandlerFactory = listHandler("channel", true)
    override fun getPlaylistLHFactory(): ListLinkHandlerFactory? = null
    override fun getCommentsLHFactory(): ListLinkHandlerFactory? = null
    override fun getSuggestionExtractor(): SuggestionExtractor? = null
    override fun getSubscriptionExtractor(): SubscriptionExtractor? = null
    override fun getPlaylistExtractor(linkHandler: ListLinkHandler): PlaylistExtractor = throw UnsupportedOperationException("Fixture playlists are metadata only")
    override fun getCommentsExtractor(linkHandler: ListLinkHandler): CommentsExtractor = throw UnsupportedOperationException("Fixture comments are not implemented")

    override fun getKioskList(): KioskList = KioskList(this).apply {
        val handler = listHandler("kiosk")
        addKioskEntry({ _, url, kioskId -> FixtureKiosk(this@FixtureService, handler.fromUrl(url), kioskId) }, handler, "live")
        setDefaultKiosk("live")
    }

    override fun getSearchExtractor(queryHandler: SearchQueryHandler): SearchExtractor = FixtureSearch(this, queryHandler)
    override fun getStreamExtractor(linkHandler: LinkHandler): StreamExtractor = FixtureStream(this, linkHandler)
    override fun getChannelExtractor(linkHandler: ListLinkHandler): ChannelExtractor = FixtureChannel(this, linkHandler)
    override fun getChannelTabExtractor(linkHandler: ListLinkHandler): ChannelTabExtractor = FixtureChannelTab(this, linkHandler)
}

private fun items(document: JsonObject): List<JsonObject> = document.getArray("items").stream()
    .filter { it is JsonObject }.map { it as JsonObject }.toList()

private fun mixedPage(service: StreamingService, document: JsonObject): InfoItemsPage<InfoItem> {
    val collector = MultiInfoItemsCollector(service.serviceId)
    for (item in items(document)) {
        when (item.getString("type", "stream")) {
            "channel" -> collector.commit(FixtureChannelItem(item, service.baseUrl))
            "playlist" -> collector.commit(FixturePlaylistItem(item, service.baseUrl))
            else -> collector.commit(FixtureStreamItem(item, service.baseUrl))
        }
    }
    return InfoItemsPage(collector, null)
}

private class FixtureSearch(service: StreamingService, handler: SearchQueryHandler) : SearchExtractor(service, handler) {
    private lateinit var page: JsonObject
    override fun onFetchPage(downloader: Downloader) {
        page = FixtureData.page(downloader, url)
    }
    override fun getInitialPageInternal(): InfoItemsPage<InfoItem> = mixedPage(service, page)
    override fun getPageInternal(page: Page): InfoItemsPage<InfoItem> = InfoItemsPage.emptyPage()
}

private class FixtureKiosk(service: StreamingService, handler: ListLinkHandler, kioskId: String) : KioskExtractor<StreamInfoItem>(service, handler, kioskId) {
    private lateinit var page: JsonObject
    override fun onFetchPage(downloader: Downloader) {
        page = FixtureData.page(downloader, url)
    }
    override fun getName(): String = "live"
    override fun getInitialPage(): InfoItemsPage<StreamInfoItem> {
        val collector = StreamInfoItemsCollector(serviceId)
        items(page).forEach { collector.commit(FixtureStreamItem(it, service.baseUrl)) }
        return InfoItemsPage(collector, null)
    }
    override fun getPage(page: Page): InfoItemsPage<StreamInfoItem> = InfoItemsPage.emptyPage()
}

private class FixtureChannel(service: StreamingService, handler: ListLinkHandler) : ChannelExtractor(service, handler) {
    private lateinit var page: JsonObject
    override fun onFetchPage(downloader: Downloader) {
        page = FixtureData.page(downloader, url)
    }
    override fun getName(): String = page.getString("name", "Fixture uploader")
    override fun getDescription(): String = page.getString("description", "Fixture channel")
    override fun getSubscriberCount(): Long = page.getLong("subscribers", 123L)
    override fun getAvatarUrl(): String = page.getString("avatar", "https://media.example.invalid/avatar.png")
    override fun getTabs(): List<ListLinkHandler> = listOf(
        ListLinkHandler("$url/videos", "$url/videos", id, listOf(FilterItem(0, ChannelTabs.VIDEOS)), emptyList())
    )
}

private class FixtureChannelTab(service: StreamingService, handler: ListLinkHandler) : ChannelTabExtractor(service, handler) {
    private lateinit var page: JsonObject
    override fun onFetchPage(downloader: Downloader) {
        page = FixtureData.page(downloader, url)
    }
    override fun getInitialPage(): InfoItemsPage<InfoItem> = mixedPage(service, page)
    override fun getPage(page: Page): InfoItemsPage<InfoItem> = InfoItemsPage.emptyPage()
}

private class FixtureStream(service: StreamingService, handler: LinkHandler) : StreamExtractor(service, handler) {
    private lateinit var page: JsonObject
    override fun onFetchPage(downloader: Downloader) {
        page = FixtureData.page(downloader, url)
    }
    override fun getName(): String = page.getString("name")
    override fun getUploaderName(): String = page.getString("uploader")
    override fun getUploaderUrl(): String = FixtureData.url(service.baseUrl, page.getString("uploaderUrl", "/channel/fixture"))
    override fun getThumbnailUrl(): String = page.getString("thumbnail")
    override fun getLength(): Long = page.getLong("duration", 0L)
    override fun getViewCount(): Long = page.getLong("views", -1L)
    override fun getDescription(): Description = Description(page.getString("description", "Fixture lesson"), Description.PLAIN_TEXT)
    override fun getTextualUploadDate(): String? = page.getString("uploadDate", null)
    override fun getUploadDate(): DateWrapper? = FixtureData.date(textualUploadDate)
    override fun getStreamType(): StreamType = if (hlsUrl.isEmpty()) StreamType.VIDEO_STREAM else StreamType.LIVE_STREAM
    override fun getHlsUrl(): String = page.getString("hls", "")
    override fun getAudioStreams(): List<AudioStream> = emptyList()
    override fun getVideoOnlyStreams(): List<VideoStream> = emptyList()
    private fun headers(): Map<String, String> = mapOf("Referer" to url, "Origin" to service.baseUrl)
    override fun getVideoStreams(): List<VideoStream> = listOf(
        VideoStream.Builder()
            .setId("fixture-video")
            .setContent(if (hlsUrl.isEmpty()) page.getString("video") else hlsUrl, true)
            .setMediaFormat(MediaFormat.MPEG_4)
            .setDeliveryMethod(if (hlsUrl.isEmpty()) DeliveryMethod.PROGRESSIVE_HTTP else DeliveryMethod.HLS)
            .setResolution("720p")
            .setIsVideoOnly(false)
            .setRequestHeaders(headers())
            .setCacheable(false)
            .build()
    )
    override fun getSubtitlesDefault(): List<SubtitlesStream> = page.getString("subtitles", null)?.let { subtitle ->
        listOf(
            SubtitlesStream.Builder()
                .setId("fixture-captions")
                .setContent(subtitle, true)
                .setMediaFormat(MediaFormat.VTT)
                .setLanguageCode("en")
                .setAutoGenerated(false)
                .setRequestHeaders(headers())
                .setCacheable(false)
                .build()
        )
    } ?: emptyList()
}
