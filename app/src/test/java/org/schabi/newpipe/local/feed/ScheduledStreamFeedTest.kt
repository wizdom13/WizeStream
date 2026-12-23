/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import android.app.Application
import android.text.format.DateUtils
import androidx.room.Room
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.channel.ChannelTabInfo
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.localization.TimeAgoPatternsManager
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeLockupStreamInfoItemExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.feed.service.FeedFetchMode
import org.schabi.newpipe.local.feed.service.FeedFetchPolicy
import org.schabi.newpipe.local.feed.service.ScheduledLiveFeedSupplement
import org.schabi.newpipe.util.UpcomingStreamCountdown

/** Captured provider metadata passes through extraction, real Room storage and the list label. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "en-rGB")
class ScheduledStreamFeedTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val field = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previous: Any? = null
    private lateinit var database: AppDatabase
    private lateinit var manager: FeedDatabaseManager
    private var subscription = 0L

    @Before
    fun setUp() {
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
        previous = field.get(null)
        field.set(null, database)
        manager = FeedDatabaseManager(context, SubscriptionEntity.DEFAULT_PROFILE_ID)
        subscription = database.subscriptionDAO().insert(SubscriptionEntity(serviceId = 0, url = "https://example.com/channel", name = "Channel"))
    }

    @After
    fun tearDown() {
        field.set(null, previous)
        database.close()
        RxJavaPlugins.reset()
    }

    @Test
    fun extractedPremiereRetainsPreciseDateAndCountdownAfterFeedStorage() {
        val item = extract("abcdefghijk", "Premieres 14/08/2025, 13:00")
        save(item)
        val restored = visible(true).single().stream.toStreamInfoItem()
        assertEquals(true, restored.upcomingStatus)
        assertEquals(OffsetDateTime.parse("2025-08-14T13:00:00Z"), restored.uploadDate!!.offsetDateTime())
        assertEquals(false, restored.uploadDate!!.isApproximation)
        val start = OffsetDateTime.parse("2025-08-14T13:00:00Z").toInstant().toEpochMilli()
        val localStart = DateUtils.formatDateTime(
            context,
            start,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME
        )
        assertEquals(
            "starts in ${DateUtils.formatElapsedTime(3600)} · ${localStart.lowercase(Locale.ROOT)}",
            UpcomingStreamCountdown.label(context, restored, start - DateUtils.HOUR_IN_MILLIS)
                ?.lowercase(Locale.ROOT)
        )
        assertNull(UpcomingStreamCountdown.label(context, restored, OffsetDateTime.parse("2025-08-14T14:00:00Z").toInstant().toEpochMilli()))
    }

    @Test
    fun russianLiveCardKeepsItsScheduleOnTheChannelAndThroughBothFeedRefreshPaths() {
        val card = javaClass.getResourceAsStream("/youtube/scheduled-streams/russian-live-lockup.json")!!.use {
            JsonParser.`object`().from(it)
        }
        val parser = TimeAgoPatternsManager.getTimeAgoParserFor(Localization("ru", "RU"))
        val item = StreamInfoItemsCollector(0).apply { commit(YoutubeLockupStreamInfoItemExtractor(card, parser)) }.items.single()
        val start = OffsetDateTime.parse("2026-12-19T01:05:00Z")
        val now = start.minusHours(1)
        val nowMillis = now.toInstant().toEpochMilli()
        assertEquals(true, item.upcomingStatus)
        assertEquals(start, item.uploadDate?.offsetDateTime())
        val channelLabel = UpcomingStreamCountdown.label(context, item, nowMillis)
        assertNotNull(channelLabel)

        val livePage = listOf(item)
        assertEquals(livePage, ScheduledLiveFeedSupplement.merge(emptyList(), livePage))
        val sparseCopy = StreamInfoItem(item.serviceId, item.url, item.name, StreamType.VIDEO_STREAM).apply {
            uploadDate = DateWrapper(now.minusDays(1))
        }
        val fullRefresh = FeedFetchPolicy(FeedFetchMode.TODAY, now, ZoneOffset.UTC).select(listOf(sparseCopy, item))
        assertEquals(livePage, fullRefresh)

        save(fullRefresh.single())
        val restored = visible(true).single().stream.toStreamInfoItem()
        assertEquals(start, restored.uploadDate?.offsetDateTime())
        assertEquals(channelLabel, UpcomingStreamCountdown.label(context, restored, nowMillis))
        assertEquals(emptyList<Any>(), visible(false))
    }

    @Test
    fun bothDatedAndUnknownScheduledItemsRemainInTheFeedUntilUpcomingVisibilityIsDisabled() {
        val dated = extract("abcdefghijk", "Premieres 14/08/2025, 13:00")
        val undated = extract("lmnopqrstuv", "Scheduled")
        save(dated, undated)
        val shown = visible(true).associateBy { it.stream.url }
        assertEquals(setOf(dated.url, undated.url), shown.keys)
        assertNotNull(shown.getValue(dated.url).stream.uploadDate)
        assertNull(shown.getValue(undated.url).stream.uploadDate)
        assertEquals(true, shown.getValue(undated.url).stream.upcomingStatus)
        assertEquals(emptyList<Any>(), visible(false))
    }

    @Test
    fun videosOnlyPremiereMissingFromRssSurvivesStorageAndRespectsUpcomingFilter() {
        val scheduled = extract("abcdefghijk", "Premieres 14/08/2025, 13:00")
        val channel = "https://www.youtube.com/channel/UCabcdefghijklmnopqrstuv"
        val errors = mutableListOf<Throwable>()
        val items = ScheduledLiveFeedSupplement.load(
            emptyList(),
            channel,
            { true },
            errors,
            setOf(ChannelTabs.VIDEOS)
        ) { tab ->
            assertEquals("$channel/videos", tab.url)
            ChannelTabInfo(0, tab).apply { relatedItems = listOf(scheduled) }
        }
        assertEquals(emptyList<Throwable>(), errors)
        save(*items.toTypedArray())
        val stored = visible(true).single().stream
        assertEquals(scheduled.url, stored.url)
        assertEquals(true, stored.upcomingStatus)
        assertEquals(scheduled.uploadDate!!.offsetDateTime(), stored.uploadDate)
        assertEquals(emptyList<Any>(), visible(false))
    }

    @Test
    fun rssRefreshCannotReplaceUpcomingCountdownOrInventUnknownSchedule() {
        val scheduled = extract("abcdefghijk", "Premieres 14/08/2025, 13:00")
        val unknown = extract("lmnopqrstuv", "Scheduled")
        save(scheduled, unknown)
        val rss = listOf(scheduled, unknown).map { item ->
            StreamInfoItem(0, item.url, item.name, StreamType.VIDEO_STREAM).apply {
                uploadDate = DateWrapper(OffsetDateTime.parse("2025-08-13T12:00:00Z"))
            }
        }
        save(*rss.toTypedArray())
        val restored = visible(true).associateBy { it.stream.url }
        assertEquals(scheduled.uploadDate!!.offsetDateTime(), restored.getValue(scheduled.url).stream.uploadDate)
        assertNull(restored.getValue(unknown.url).stream.uploadDate)
        assertEquals(true, restored.getValue(unknown.url).stream.upcomingStatus)
        assertEquals(emptyList<Any>(), visible(false))
    }

    private fun save(vararg items: StreamInfoItem) = database.runInTransaction {
        manager.upsertAll(subscription, items.toList(), oldestAllowedDate = OffsetDateTime.parse("2025-08-13T00:00:00Z"))
    }

    private fun visible(upcoming: Boolean) = manager.getStreams(
        FeedGroupEntity.GROUP_ALL_ID,
        true,
        true,
        upcoming,
        FeedScope(0, SubscriptionEntity.YOUTUBE_MODE_REGULAR)
    ).blockingGet()!!

    private fun extract(id: String, schedule: String): StreamInfoItem {
        val card: JsonObject = javaClass.getResourceAsStream("/youtube/scheduled-streams/lockup-premiere.json")!!.use {
            JsonParser.`object`().from(it)
        }
        card["contentId"] = id
        card.getObject("metadata").getObject("lockupMetadataViewModel").getObject("metadata")
            .getObject("contentMetadataViewModel").getArray("metadataRows").getObject(1)
            .getArray("metadataParts").getObject(1).getObject("text")["content"] = schedule
        val parser = TimeAgoPatternsManager.getTimeAgoParserFor(Localization("en", "GB"))
        return StreamInfoItemsCollector(0).apply { commit(YoutubeLockupStreamInfoItemExtractor(card, parser)) }.items.single()
    }
}
