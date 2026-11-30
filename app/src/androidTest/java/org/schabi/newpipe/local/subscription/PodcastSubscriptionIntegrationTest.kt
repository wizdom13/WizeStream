/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.downloader.StreamingResponse
import org.schabi.newpipe.extractor.feed.FeedInfo
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.rss.RssEpisodeSnapshot
import org.schabi.newpipe.extractor.services.rss.RssEpisodeStorage
import org.schabi.newpipe.extractor.services.rss.RssEpisodeStore
import org.schabi.newpipe.extractor.services.rss.RssEpisodeStoreFactory
import org.schabi.newpipe.extractor.services.rss.RssFeed
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.testUtil.TestDatabase

@RunWith(AndroidJUnit4::class)
class PodcastSubscriptionIntegrationTest {
    @get:Rule
    val database = TestDatabase()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var originalDownloader: Downloader
    private lateinit var originalLocalization: Localization
    private lateinit var originalCountry: ContentCountry
    private lateinit var originalStorage: RssEpisodeStoreFactory
    private lateinit var profileA: String
    private lateinit var profileB: String

    @Before
    fun setUp() {
        profileA = ProfileManager.getActiveProfileId(context)
        profileB = requireNotNull(ProfileManager.createProfile(context, "Podcast Room fixture")).id
        originalDownloader = NewPipe.getDownloader()
        originalLocalization = NewPipe.getPreferredLocalization()
        originalCountry = NewPipe.getPreferredContentCountry()
        originalStorage = RssEpisodeStorage.setFactory {
            object : RssEpisodeStore {
                override fun load(feedUrl: String, episodeId: String): RssEpisodeSnapshot? = null

                override fun save(feed: RssFeed) = Unit
            }
        }
        val date = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(java.time.ZoneOffset.UTC))
        val xml = """<rss version="2.0"><channel><title>Offline fixture show</title><link>https://shows.example/</link>
            <description>Audio and video episodes</description>
            <item><guid>undated-audio</guid><title>Undated audio</title><enclosure url="https://media.example/audio.mp3" type="audio/mpeg" length="100"/></item>
            <item><guid>undated-video</guid><title>Undated video</title><enclosure url="https://media.example/video.mp4" type="video/mp4" length="200"/></item>
            <item><guid>dated-audio</guid><title>Dated audio</title><pubDate>$date</pubDate><enclosure url="https://media.example/recent.mp3" type="audio/mpeg" length="300"/></item>
            </channel></rss>"""
        NewPipe.init(
            object : Downloader() {
                override fun execute(request: Request): Response = throw AssertionError("Unexpected buffered request")

                override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall = throw AssertionError("Unexpected async request")

                override fun getStreaming(url: String, headers: Map<String, List<String>>?, localization: Localization?): StreamingResponse {
                    assertEquals(FEED_URL, url)
                    return StreamingResponse(200, mapOf("Content-Type" to listOf("application/rss+xml")), xml.byteInputStream(), url)
                }
            },
            originalLocalization,
            originalCountry
        )
    }

    @After
    fun tearDown() {
        NewPipe.init(originalDownloader, originalLocalization, originalCountry)
        RssEpisodeStorage.setFactory(originalStorage)
        ProfileManager.setActiveProfile(context, profileA)
        ProfileManager.deleteProfile(context, profileB)
    }

    @Test
    fun parsedPodcastSubscriptionsPopulateWhatsNewWithAudioVideoAndUndatedEpisodesPerProfile() {
        val service = ServiceList.Podcasts
        val url = RssLinks.channelUrl(FEED_URL)
        val channel = ChannelInfo.getInfo(service, url)
        val managerA = SubscriptionManager(context, profileA)
        val managerB = SubscriptionManager(context, profileB)
        val subscriptionA = managerA.insertSubscriptionAndReturn(SubscriptionEntity.from(channel))
        val subscriptionB = managerB.insertSubscriptionAndReturn(SubscriptionEntity.from(channel))
        val episodes = FeedInfo.getInfo(requireNotNull(service.getFeedExtractor(url))).relatedItems
        assertEquals(3, episodes.size)
        assertEquals(setOf(StreamType.AUDIO_STREAM, StreamType.VIDEO_STREAM), episodes.map { it.streamType }.toSet())
        assertEquals(2, episodes.count { it.uploadDate == null })

        val feedA = FeedDatabaseManager(context, profileA)
        val feedB = FeedDatabaseManager(context, profileB)
        feedA.upsertAll(subscriptionA.uid, episodes)
        assertTrue(ProfileManager.setActiveProfile(context, profileB))
        assertEquals(setOf("Undated audio", "Undated video", "Dated audio"), titles(feedA))
        assertTrue(titles(feedB).isEmpty())

        feedB.upsertAll(subscriptionB.uid, episodes.filter { it.name == "Undated audio" })
        assertEquals(setOf("Undated audio"), titles(feedB))
        assertEquals(3, titles(feedA).size)
        managerA.deleteSubscription(service.serviceId, url).blockingAwait()
        assertTrue(titles(feedA).isEmpty())
        assertEquals(setOf("Undated audio"), titles(feedB))
        assertEquals(1, managerB.subscriptions().blockingFirst().size)
    }

    private fun titles(manager: FeedDatabaseManager): Set<String> = manager.getStreams(
        FeedGroupEntity.GROUP_ALL_ID,
        includePlayedStreams = true,
        includePartiallyPlayedStreams = true,
        includeFutureStreams = true,
        scope = FeedScope(ServiceList.Podcasts.serviceId, SubscriptionEntity.YOUTUBE_MODE_REGULAR)
    ).blockingGet().orEmpty().map { it.stream.title }.toSet()

    companion object {
        private const val FEED_URL = "https://shows.example/rss-fixture.xml"
    }
}
