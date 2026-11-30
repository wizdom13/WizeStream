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
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.feed.FeedInfo
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.subscription.SubscriptionExtractor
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
    fun unavailableDiscoveryDoesNotAdvertiseAnEmptySearchOrKiosk() {
        assertNull(service.searchQHFactory)
        assertTrue(service.kioskList.availableKiosks.isEmpty())
        assertNull(service.kioskList.defaultKioskId)
        assertThrows(ContentNotSupportedException::class.java) { service.getSearchExtractor("query") }
        assertThrows(ContentNotSupportedException::class.java) { service.getSearchExtractor("query", emptyList(), emptyList()) }
        assertThrows(ContentNotSupportedException::class.java) { service.getSearchExtractor(SearchQueryHandler("", "", "query", emptyList(), emptyList())) }
    }

    private fun info(id: String): StreamInfo = StreamInfo.getInfo(service, RssLinks.episodeUrl(feedUrl, id))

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
