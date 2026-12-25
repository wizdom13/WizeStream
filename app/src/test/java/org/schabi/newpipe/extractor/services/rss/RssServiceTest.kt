/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.CancellationException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.download.DownloadSourcePolicy
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelTabInfo
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.downloader.StreamingResponse
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.feed.FeedInfo
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.subscription.SubscriptionExtractor
import org.schabi.newpipe.fragments.list.videos.RelatedItemsInfo
import org.schabi.newpipe.player.helper.PlayerHelper
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.playqueue.PlayQueueItem.SourceType

class RssServiceTest {
    private val previousDownloader = NewPipe.getDownloader()
    private val previousLocalization = NewPipe.getPreferredLocalization()
    private val previousCountry = NewPipe.getPreferredContentCountry()
    private lateinit var previousFactory: RssEpisodeStoreFactory
    private val service = RssService(11)
    private val feedUrl = "https://feeds.example.org/show.xml"
    private val channelUrl = RssLinks.channelUrl(feedUrl)
    private var storage: RssEpisodeStore = MemoryStore()
    private var captures = 0
    private val bodies = mutableListOf<TrackedInput>()
    private val requests = mutableListOf<String>()
    private var response = Fixture(feed())
    private var onRequest: () -> Unit = {}

    @Before
    fun setup() {
        previousFactory = RssEpisodeStorage.setFactory {
            captures++
            storage
        }
        NewPipe.init(object : Downloader() {
            override fun execute(request: Request): Response = throw AssertionError("Podcast XML must use the bounded streaming transport")

            override fun executeAsync(request: Request, callback: AsyncCallback) = throw AssertionError("Unexpected asynchronous extraction")

            override fun getStreaming(url: String, headers: Map<String, List<String>>?, localization: Localization?, timeoutMs: Long): StreamingResponse {
                assertEquals(feedUrl, url)
                assertEquals(30000L, timeoutMs)
                assertFalse(headers.orEmpty().keys.any { it.equals("Authorization", true) || it.equals("Cookie", true) })
                requests += url
                onRequest()
                val body = TrackedInput(response.xml.toByteArray()).also(bodies::add)
                return StreamingResponse(response.status, response.headers, body, response.finalUrl ?: url)
            }
        })
    }

    @After
    fun reset() {
        RssEpisodeStorage.setFactory(previousFactory)
        NewPipe.init(previousDownloader, previousLocalization, previousCountry)
    }

    @Test
    fun channelFeedAndPodcastTabExposeTheSameEpisodeIdentities() {
        val channel = ChannelInfo.getInfo(service, channelUrl)
        assertTrue(channel.errors.toString(), channel.errors.isEmpty())
        assertEquals(channelUrl, channel.url)
        assertEquals(channelUrl, channel.originalUrl)
        assertEquals("Independent show", channel.name)
        assertEquals(feedUrl, channel.feedUrl)
        assertEquals(listOf(ChannelTabs.PODCASTS), channel.tabs.map { it.contentFilters.single().name })
        val tab = ChannelTabInfo.getInfo(service, channel.tabs.single())
        val feed = FeedInfo.getInfo(service, channelUrl)
        assertEquals(tab.relatedItems.map { it.url }, feed.relatedItems.map { it.url })
        assertEquals(listOf(StreamType.AUDIO_STREAM, StreamType.VIDEO_STREAM), feed.relatedItems.map { it.streamType })
        assertTrue(feed.relatedItems.all { it.uploaderUrl == channelUrl })
        assertNull(feed.nextPage)
        assertNull(tab.nextPage)
        assertTrue(bodies.all { it.closed })
        assertEquals(2, (storage as MemoryStore).snapshots.size)
    }

    @Test
    fun progressiveAudioAndVideoReuseRemoteQueueAndDownloadContracts() {
        val audio = info("audio-guid")
        assertTrue(audio.errors.toString(), audio.errors.isEmpty())
        assertEquals(StreamType.AUDIO_STREAM, audio.streamType)
        assertEquals(83L, audio.duration)
        assertEquals("Independent show", audio.uploaderName)
        assertEquals(channelUrl, audio.uploaderUrl)
        assertEquals(MediaFormat.MP3, audio.audioStreams.single().format)
        assertEquals(DeliveryMethod.PROGRESSIVE_HTTP, audio.audioStreams.single().deliveryMethod)
        assertTrue(audio.audioStreams.single().isUrl)
        assertTrue(DownloadSourcePolicy.hasDownload(audio))
        assertEquals(SourceType.REMOTE, PlayQueueItem(audio).sourceType)
        assertEquals(RssLinks.episodeUrl(feedUrl, "audio-guid"), audio.url)
        assertEquals(audio.url, audio.originalUrl)

        val video = info("video-guid")
        assertEquals(StreamType.VIDEO_STREAM, video.streamType)
        assertEquals(MediaFormat.MPEG_4, video.videoStreams.single().format)
        assertFalse(video.videoStreams.single().isVideoOnly)
        assertTrue(video.videoOnlyStreams.isEmpty())
        assertTrue(DownloadSourcePolicy.hasDownload(video))
        assertEquals(18, video.ageLimit)
    }

    @Test
    fun bbcPodcastUsesHttpsForLiveAndSavedEnclosuresWithoutChangingTheEpisodeId() {
        val original = "http://open.live.bbc.co.uk/podcast.mp3"
        val show = "http://ichef.bbci.co.uk/show.jpg"
        val image = "http://ichef.bbci.co.uk/episode.jpg"
        response = Fixture(
            feed(original).replace("https://images.example.org/show.jpg", show)
                .replace("<guid isPermaLink=\"false\">audio-guid</guid>", "<itunes:image href=\"$image\"/>")
        )
        val listing = FeedInfo.getInfo(service, channelUrl).relatedItems.first() as StreamInfoItem
        assertEquals(RssLinks.episodeUrl(feedUrl, original), listing.url)
        assertEquals(image.replaceFirst("http:", "https:"), listing.thumbnailUrl)
        repeat(2) {
            val episode = info(original)
            assertEquals(original.replaceFirst("http:", "https:"), episode.audioStreams.single().content)
            assertEquals(image.replaceFirst("http:", "https:"), episode.thumbnails.single().url)
            assertEquals(show.replaceFirst("http:", "https:"), episode.uploaderAvatars.single().url)
            response = Fixture("unavailable", status = 503)
        }
    }

    @Test
    fun audioEpisodeKeepsShowArtworkAvailableForAPlaybackFallback() {
        response = Fixture(feed().replace("<title>Audio episode</title>", "<title>Audio episode</title><itunes:image href=\"https://images.example.org/episode.jpg\"/>"))
        val episode = info("audio-guid")
        assertEquals(listOf("https://images.example.org/episode.jpg"), episode.thumbnails.map { it.url })
        assertEquals(listOf("https://images.example.org/show.jpg"), episode.uploaderAvatars.map { it.url })

        response = Fixture(feed())
        val withoutEpisodeImage = info("audio-guid")
        assertEquals(listOf("https://images.example.org/show.jpg"), withoutEpisodeImage.thumbnails.map { it.url })
        assertEquals(listOf("https://images.example.org/show.jpg"), withoutEpisodeImage.uploaderAvatars.map { it.url })
    }

    @Test
    fun relatedEpisodesReuseOneFetchAndPreservePublisherOrderAndMetadata() {
        response = Fixture(relatedFeed())
        val episode = info("current-guid")
        val related = episode.relatedItems.filterIsInstance<StreamInfoItem>()

        assertTrue(episode.errors.toString(), episode.errors.isEmpty())
        assertEquals(listOf("first-guid", "last-guid").map { RssLinks.episodeUrl(feedUrl, it) }, related.map { it.url })
        assertEquals(listOf("First video", "Last audio"), related.map { it.name })
        assertEquals(listOf(StreamType.VIDEO_STREAM, StreamType.AUDIO_STREAM), related.map { it.streamType })
        assertTrue(related.all { it.serviceId == service.serviceId && it.uploaderName == "Independent show" && it.uploaderUrl == channelUrl })
        assertEquals(65L, related.first().duration)
        assertEquals("<p>Publisher description</p>", related.first().shortDescription)
        assertEquals("2025-11-01T10:00Z", requireNotNull(related.first().uploadDate).offsetDateTime().toString())
        assertEquals("https://images.example.org/video.jpg", related.first().thumbnailUrl)
        assertEquals("https://images.example.org/show.jpg", related.last().thumbnailUrl)
        assertEquals("https://images.example.org/show.jpg", related.first().uploaderAvatarUrl)
        assertEquals(episode.relatedItems, RelatedItemsInfo(episode).relatedItems)
        assertEquals(listOf(feedUrl), requests)
        assertEquals(1, captures)
        assertTrue(bodies.all { it.closed })
    }

    @Test
    fun relatedAtomEpisodesKeepOpaqueIdsAndOriginalFeedIdentityAfterRedirect() {
        val currentId = "tag:show.example,2026:current+/1"
        val siblingId = "tag:show.example,2026:other+/2"
        response = Fixture(
            """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Atom show</title><logo>../art/show.jpg</logo>
              <entry><id>$currentId</id><title>Current</title><link rel="enclosure" href="../media/current.mp3" type="audio/mpeg"/></entry>
              <entry><id>$siblingId</id><title>Sibling</title><link rel="enclosure" href="../media/sibling.mp3" type="audio/mpeg"/></entry>
            </feed>
            """.trimIndent(),
            finalUrl = "https://cdn.example.org/shows/current/feed.xml"
        )

        val episode = info(currentId)
        val sibling = episode.relatedItems.single() as StreamInfoItem
        assertTrue(episode.errors.toString(), episode.errors.isEmpty())
        assertEquals(RssLinks.episodeUrl(feedUrl, siblingId), sibling.url)
        assertEquals(channelUrl, sibling.uploaderUrl)
        assertEquals("https://cdn.example.org/shows/art/show.jpg", sibling.thumbnailUrl)
        assertEquals("https://cdn.example.org/shows/media/sibling.mp3", (storage as MemoryStore).load(feedUrl, siblingId)!!.episode.enclosures.single().url)
        assertEquals(listOf(feedUrl), requests)
    }

    @Test
    fun currentEpisodeIsExcludedByIdentityWhenTitlesMatchAndEnclosureChanges() {
        response = Fixture(relatedFeed().replace("First video", "Current episode"))
        val first = info("current-guid")
        response = Fixture(relatedFeed("https://media.example.org/replacement.mp3").replace("First video", "Current episode"))
        val updated = info("current-guid")

        assertEquals(first.url, updated.url)
        assertEquals("https://media.example.org/replacement.mp3", updated.audioStreams.single().content)
        assertEquals(first.relatedItems.map { it.url }, updated.relatedItems.map { it.url })
        assertTrue(updated.relatedItems.none { it.url == updated.url })
        assertEquals("Current episode", updated.relatedItems.first().name)
        assertEquals(2, updated.relatedItems.size)
    }

    @Test
    fun singleEpisodeFeedHasNoRelatedItemsOrAutoplayCandidate() {
        response = Fixture(
            """
            <rss version="2.0"><channel><title>One episode</title>
              <item><guid>only-guid</guid><title>Only episode</title><enclosure url="https://media.example.org/only.mp3" type="audio/mpeg"/></item>
            </channel></rss>
            """.trimIndent()
        )
        val episode = info("only-guid")

        assertTrue(episode.errors.toString(), episode.errors.isEmpty())
        assertTrue(episode.relatedItems.isEmpty())
        assertNull(PlayerHelper.autoQueueOf(episode, listOf(PlayQueueItem(episode))))
        assertEquals(listOf(feedUrl), requests)
    }

    @Test
    fun removedEpisodeUsesSavedEnclosureAndFreshSiblingsButFeedFailureHasNoRelatedItems() {
        val first = info("audio-guid")
        response = Fixture(relatedFeed())
        val removed = info("audio-guid")

        assertEquals(first.audioStreams.single().content, removed.audioStreams.single().content)
        assertEquals(listOf("first-guid", "current-guid", "last-guid").map { RssLinks.episodeUrl(feedUrl, it) }, removed.relatedItems.map { it.url })
        response = Fixture("unavailable", status = 503)
        val fallback = info("audio-guid")
        assertEquals(first.audioStreams.single().content, fallback.audioStreams.single().content)
        assertTrue(fallback.relatedItems.isEmpty())
        assertEquals(3, requests.size)
        assertTrue(bodies.all { it.closed })
    }

    @Test
    fun podcastAutoplaySkipsCurrentAndQueuedEpisodesAndStopsWhenExhausted() {
        response = Fixture(relatedFeed())
        val episode = info("current-guid")
        val siblings = episode.relatedItems.map { PlayQueueItem(it as StreamInfoItem) }
        val queue = mutableListOf(PlayQueueItem(episode))

        assertEquals(siblings.first().url, PlayerHelper.autoQueueOf(episode, queue)!!.item!!.url)
        queue += siblings.first()
        assertEquals(siblings.last().url, PlayerHelper.autoQueueOf(episode, queue)!!.item!!.url)
        queue += siblings.last()
        assertNull(PlayerHelper.autoQueueOf(episode, queue))
        assertEquals(listOf(feedUrl), requests)
    }

    @Test
    fun streamIdsIncludeTheFeedAndRoundTripThroughTheLinkFactory() {
        val first = info("audio-guid")
        val other = service.getStreamExtractor(RssLinks.episodeUrl("https://feeds.example.org/another.xml", "audio-guid"))
        val links = service.streamLHFactory
        assertNotEquals(first.id, other.id)
        assertEquals(first.id, links.getId(first.url))
        assertEquals(first.url, links.fromId(first.id).url)
        assertEquals(other.url, links.fromId(other.id).url)
    }

    @Test
    fun sameGuidKeepsIdentityWhenTheEnclosureChanges() {
        val first = info("audio-guid")
        response = Fixture(feed("https://media.example.org/replacement.mp3?key=next"))
        val updated = info("audio-guid")
        assertEquals(first.url, updated.url)
        assertEquals(first.id, updated.id)
        assertEquals("https://media.example.org/replacement.mp3?key=next", updated.audioStreams.single().content)
        assertEquals(updated.audioStreams.single().content, (storage as MemoryStore).load(feedUrl, "audio-guid")!!.episode.enclosures.single().url)
    }

    @Test
    fun savedEnclosureSurvivesEpisodeRemovalAndTemporaryFeedFailure() {
        val first = info("audio-guid")
        response = Fixture("<rss version='2.0'><channel><title>Independent show</title></channel></rss>")
        assertEquals(first.audioStreams.single().content, info("audio-guid").audioStreams.single().content)
        response = Fixture("unavailable", status = 503)
        assertEquals(first.audioStreams.single().content, info("audio-guid").audioStreams.single().content)
        assertTrue(bodies.all { it.closed })
    }

    @Test
    fun absentEpisodeWithoutSnapshotFailsAndDoesNotBorrowAnotherIdentity() {
        response = Fixture("<rss version='2.0'><channel><title>Independent show</title></channel></rss>")
        assertThrows(ContentNotAvailableException::class.java) { info("missing") }
        val otherFeed = RssFeedParser.parse(feed().byteInputStream(), "https://other.example.org/feed")
        storage = object : RssEpisodeStore {
            override fun load(feedUrl: String, episodeId: String): RssEpisodeSnapshot = RssEpisodeSnapshot(otherFeed.metadata, otherFeed.episodes.first())

            override fun save(feed: RssFeed) = Unit
        }
        assertThrows(ContentNotAvailableException::class.java) { info("audio-guid") }
    }

    @Test
    fun profileStoreIsCapturedOnceBeforeTheNetworkAndNotChangedAtCompletion() {
        val original = storage as MemoryStore
        val replacement = MemoryStore()
        onRequest = { storage = replacement }
        val extracted = info("audio-guid")
        assertEquals("Audio episode", extracted.name)
        assertEquals(1, captures)
        assertEquals(2, original.snapshots.size)
        assertTrue(replacement.snapshots.isEmpty())
    }

    @Test
    fun optionalStoreLoadAndSaveFailuresDoNotPreventFreshExtraction() {
        storage = object : RssEpisodeStore {
            override fun load(feedUrl: String, episodeId: String): RssEpisodeSnapshot? = throw IOException("Corrupt local snapshot")

            override fun save(feed: RssFeed) = throw IOException("Disk full")
        }
        assertEquals("Audio episode", info("audio-guid").name)
        val channel = ChannelInfo.getInfo(service, channelUrl)
        assertEquals("Independent show", channel.name)
        assertEquals(2, ChannelTabInfo.getInfo(service, channel.tabs.single()).relatedItems.size)
        assertEquals(2, FeedInfo.getInfo(service, channelUrl).relatedItems.size)
    }

    @Test
    fun unavailableStoreFactoryDoesNotDisablePublicPlayback() {
        RssEpisodeStorage.setFactory { throw IOException("Could not open profile snapshots") }
        assertEquals("Audio episode", info("audio-guid").name)
        assertEquals(1, requests.size)
    }

    @Test
    fun cancellationAndFatalStorageErrorsAreNotSuppressed() {
        RssEpisodeStorage.setFactory { throw CancellationException("Profile operation cancelled") }
        assertThrows(CancellationException::class.java) { service.getStreamExtractor(RssLinks.episodeUrl(feedUrl, "audio-guid")).fetchPage() }
        RssEpisodeStorage.setFactory { throw AssertionError("fatal") }
        assertThrows(AssertionError::class.java) { service.getFeedExtractor(channelUrl).fetchPage() }
        assertTrue(requests.isEmpty())
    }

    @Test
    fun redirectedResponseResolvesRelativeEnclosureAndAlwaysClosesTheBody() {
        response = Fixture(feed("../audio/episode.mp3"), finalUrl = "https://cdn.example.org/shows/current/feed.xml")
        assertEquals("https://cdn.example.org/shows/audio/episode.mp3", info("audio-guid").audioStreams.single().content)
        assertTrue(bodies.all { it.closed })
        response = Fixture("<rss>", headers = mapOf("Content-Length" to listOf((RssLimits.DOCUMENT_BYTES + 1).toString())))
        assertThrows(ParsingException::class.java) { service.getChannelExtractor(channelUrl).fetchPage() }
        assertTrue(bodies.last().closed)
        assertEquals(0, bodies.last().bytesRead)
    }

    @Test
    fun opmlImportUsesCanonicalChannelsWithoutNetworkRequests() {
        val extractor = service.subscriptionExtractor
        assertEquals(listOf(SubscriptionExtractor.ContentSource.INPUT_STREAM), extractor.supportedSources)
        val subscriptions = extractor.fromInputStream("<opml version='2.0'><body><outline xmlUrl='$feedUrl' text='My show'/></body></opml>".byteInputStream(), "application/octet-stream")
        assertEquals(channelUrl, subscriptions.single().url)
        assertEquals(service.serviceId, subscriptions.single().serviceId)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun directorySearchDoesNotAddAnUnimplementedDiscoveryKiosk() {
        assertEquals(RssSearchQueryHandlerFactory, service.searchQHFactory)
        assertTrue(service.kioskList.availableKiosks.isEmpty())
        assertNull(service.kioskList.defaultKioskId)
        assertTrue(service.getSearchExtractor("query") is RssSearchExtractor)
        assertTrue(service.getSearchExtractor("query", emptyList(), emptyList()) is RssSearchExtractor)
        assertTrue(service.getSearchExtractor(SearchQueryHandler("", "", "query", emptyList(), emptyList())) is RssSearchExtractor)
        assertNull(service.suggestionExtractor)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun largeFeedsBrowseAcrossPagesWithoutTruncatingSubscriptionExtraction() {
        val entries = (0..1000).joinToString("") {
            "<item><guid>$it</guid><title>Episode $it</title><enclosure url='$it.mp3' type='audio/mpeg'/></item>"
        }
        response = Fixture("<rss version='2.0'><channel><title>Show</title>$entries</channel></rss>")
        val expected = (0..1000).map { RssLinks.episodeUrl(feedUrl, it.toString()) }
        val channel = ChannelInfo.getInfo(service, channelUrl)
        assertEquals(RssLimits.BROWSE_PAGE_SIZE, channel.relatedItems.size)
        val channelUrls = channel.relatedItems.map { it.url }.toMutableList()
        var next = channel.nextPage
        while (next != null) {
            val page = ChannelInfo.getMoreItems(service, channelUrl, next)
            channelUrls += page.items.map { it.url }
            next = page.nextPage
        }
        assertEquals(expected, channelUrls)
        val tab = ChannelTabInfo.getInfo(service, channel.tabs.single())
        val tabUrls = tab.relatedItems.map { it.url }.toMutableList()
        next = tab.nextPage
        while (next != null) {
            val page = ChannelTabInfo.getMoreItems(service, channel.tabs.single(), next)
            tabUrls += page.items.map { it.url }
            next = page.nextPage
        }
        assertEquals(expected, tabUrls)
        val feed = FeedInfo.getInfo(service, channelUrl)
        assertEquals(expected, feed.relatedItems.map { it.url })
        assertNull(feed.nextPage)
        assertEquals(1001, (storage as MemoryStore).snapshots.size)
        assertTrue(bodies.all { it.closed })
    }

    @Test
    fun continuationRejectsForeignFeedAndMissingAnchor() {
        val extractor = service.getChannelExtractor(channelUrl)
        assertThrows(ParsingException::class.java) {
            extractor.getPage(org.schabi.newpipe.extractor.Page("https://other.example.org/feed", "audio-guid"))
        }
        assertTrue(requests.isEmpty())
        assertThrows(ParsingException::class.java) {
            extractor.getPage(org.schabi.newpipe.extractor.Page(feedUrl, "removed-guid"))
        }
    }

    private fun info(id: String): StreamInfo = StreamInfo.getInfo(service, RssLinks.episodeUrl(feedUrl, id))

    private fun relatedFeed(currentUrl: String = "https://media.example.org/current.mp3"): String = """
        <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
          <title>Independent show</title><itunes:image href="https://images.example.org/show.jpg"/>
          <item><guid>first-guid</guid><title>First video</title><itunes:duration>1:05</itunes:duration>
            <description><![CDATA[<p>Publisher description</p>]]></description><pubDate>Sat, 01 Nov 2025 10:00:00 GMT</pubDate>
            <itunes:image href="https://images.example.org/video.jpg"/><enclosure url="https://media.example.org/first.mp4" type="video/mp4"/></item>
          <item><guid>current-guid</guid><title>Current episode</title><enclosure url="$currentUrl" type="audio/mpeg"/></item>
          <item><guid>first-guid</guid><title>Duplicate video</title><enclosure url="https://media.example.org/duplicate.mp4" type="video/mp4"/></item>
          <item><guid>last-guid</guid><title>Last audio</title><pubDate>Sun, 01 Nov 2026 10:00:00 GMT</pubDate>
            <enclosure url="https://media.example.org/last.mp3" type="audio/mpeg"/></item>
        </channel></rss>
    """.trimIndent()

    private fun feed(audioUrl: String = "https://media.example.org/audio.mp3"): String = """
        <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
          <title>Independent show</title><description>A show</description><itunes:image href="https://images.example.org/show.jpg"/>
          <item><guid isPermaLink="false">audio-guid</guid><title>Audio episode</title><itunes:duration>1:23</itunes:duration>
            <enclosure url="$audioUrl" type="audio/mpeg"/></item>
          <item><guid>video-guid</guid><title>Video episode</title><itunes:explicit>true</itunes:explicit>
            <enclosure url="https://media.example.org/video.mp4" type="video/mp4"/></item>
        </channel></rss>
    """.trimIndent()

    private data class Fixture(val xml: String, val status: Int = 200, val finalUrl: String? = null, val headers: Map<String, List<String>> = emptyMap())

    private class TrackedInput(bytes: ByteArray) : ByteArrayInputStream(bytes) {
        var closed = false
        var bytesRead = 0

        override fun read(): Int = super.read().also { if (it >= 0) bytesRead++ }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = super.read(buffer, offset, length).also { if (it > 0) bytesRead += it }

        override fun close() {
            closed = true
            super.close()
        }
    }

    private class MemoryStore : RssEpisodeStore {
        val snapshots = mutableMapOf<Pair<String, String>, RssEpisodeSnapshot>()

        override fun load(feedUrl: String, episodeId: String): RssEpisodeSnapshot? = snapshots[feedUrl to episodeId]

        override fun save(feed: RssFeed) {
            feed.episodes.forEach { snapshots[feed.metadata.url to it.id] = RssEpisodeSnapshot(feed.metadata, it) }
        }
    }
}
