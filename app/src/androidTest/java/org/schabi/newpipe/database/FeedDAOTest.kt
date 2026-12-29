package org.schabi.newpipe.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.reactivex.rxjava3.core.Single
import java.io.IOException
import java.time.OffsetDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.database.feed.dao.FeedDAO
import org.schabi.newpipe.database.feed.dao.GroupPlaylistStatus
import org.schabi.newpipe.database.feed.model.FeedEntity
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.feed.model.FeedLastUpdatedEntity
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.stream.StreamWithState
import org.schabi.newpipe.database.stream.dao.StreamDAO
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.database.subscription.SubscriptionDAO
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.stream.StreamType

class FeedDAOTest {
    private lateinit var db: AppDatabase
    private lateinit var feedDAO: FeedDAO
    private lateinit var streamDAO: StreamDAO
    private lateinit var subscriptionDAO: SubscriptionDAO

    private val serviceId = ServiceList.YouTube.serviceId

    private val stream1 = StreamEntity(1, serviceId, "https://youtube.com/watch?v=1", "stream 1", StreamType.VIDEO_STREAM, 1000, "channel-1", "https://youtube.com/channel/1", "https://i.ytimg.com/vi/1/hqdefault.jpg", 100, "2023-01-01", OffsetDateTime.parse("2023-01-01T00:00:00Z"))
    private val stream2 = StreamEntity(2, serviceId, "https://youtube.com/watch?v=2", "stream 2", StreamType.VIDEO_STREAM, 1000, "channel-1", "https://youtube.com/channel/1", "https://i.ytimg.com/vi/1/hqdefault.jpg", 100, "2023-01-02", OffsetDateTime.parse("2023-01-02T00:00:00Z"))
    private val stream3 = StreamEntity(3, serviceId, "https://youtube.com/watch?v=3", "stream 3", StreamType.LIVE_STREAM, 1000, "channel-1", "https://youtube.com/channel/1", "https://i.ytimg.com/vi/1/hqdefault.jpg", 100, "2023-01-03", OffsetDateTime.parse("2023-01-03T00:00:00Z"))
    private val stream4 = StreamEntity(4, serviceId, "https://youtube.com/watch?v=4", "stream 4", StreamType.VIDEO_STREAM, 1000, "channel-2", "https://youtube.com/channel/2", "https://i.ytimg.com/vi/1/hqdefault.jpg", 100, "2023-08-10", OffsetDateTime.parse("2023-08-10T00:00:00Z"))
    private val stream5 = StreamEntity(5, serviceId, "https://youtube.com/watch?v=5", "stream 5", StreamType.VIDEO_STREAM, 1000, "channel-2", "https://youtube.com/channel/2", "https://i.ytimg.com/vi/1/hqdefault.jpg", 100, "2023-08-20", OffsetDateTime.parse("2023-08-20T00:00:00Z"))
    private val stream6 = StreamEntity(6, serviceId, "https://youtube.com/watch?v=6", "stream 6", StreamType.VIDEO_STREAM, 1000, "channel-3", "https://youtube.com/channel/3", "https://i.ytimg.com/vi/1/hqdefault.jpg", 100, "2023-09-01", OffsetDateTime.parse("2023-09-01T00:00:00Z"))
    private val stream7 = StreamEntity(7, serviceId, "https://youtube.com/watch?v=7", "stream 7", StreamType.VIDEO_STREAM, 1000, "channel-4", "https://youtube.com/channel/4", "https://i.ytimg.com/vi/1/hqdefault.jpg", 100, "2023-08-10", OffsetDateTime.parse("2023-08-10T00:00:00Z"))

    private val allStreams = listOf(
        stream1,
        stream2,
        stream3,
        stream4,
        stream5,
        stream6,
        stream7
    )

    @Before
    fun createDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Finish snapshot queries and invalidations before teardown closes the connection pool.
        db = Room.inMemoryDatabaseBuilder(
            context,
            AppDatabase::class.java
        )
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        feedDAO = db.feedDAO()
        streamDAO = db.streamDAO()
        subscriptionDAO = db.subscriptionDAO()
    }

    @After
    @Throws(IOException::class)
    fun closeDb() {
        db.close()
    }

    @Test
    fun allPlatformFeedsRefreshAndCountOnlySubscriptionsInTheRequestedProfileAndGroup() {
        clearAndFillTables()
        val profile = SubscriptionEntity.DEFAULT_PROFILE_ID
        val extra = SubscriptionEntity.from(channelInfo("extra", "https://example.com/channel", "Other platform"))
            .apply {
                uid = 10
                serviceId = 1
            }
        val otherProfile = SubscriptionEntity.from(channelInfo("private", "https://example.com/private", "Private"))
            .apply {
                uid = 11
                serviceId = 1
                profileId = "11111111-1111-1111-1111-111111111111"
            }
        subscriptionDAO.insertAll(listOf(extra, otherProfile))
        streamDAO.insertAll(listOf(stream1.copy(uid = 10, serviceId = 1, url = "https://example.com/video"), stream1.copy(uid = 11, serviceId = 1, url = "https://example.com/private-video")))
        feedDAO.insertAll(listOf(FeedEntity(10, 10), FeedEntity(11, 11)))
        val all = -1
        val modes = SubscriptionEntity.YOUTUBE_MODE_REGULAR or SubscriptionEntity.YOUTUBE_MODE_MUSIC
        fun ids(service: Int, group: Long = FeedGroupEntity.GROUP_ALL_ID) = feedDAO.getStreams(
            profile,
            group,
            true,
            true,
            null,
            service,
            modes
        ).blockingGet()!!.map { it.stream.uid }.toSet()
        assertEquals((1L..7L).toSet(), ids(serviceId))
        assertEquals((1L..7L).toSet() + 10L, ids(all))
        assertEquals(5L, feedDAO.notLoadedCount(profile, all, modes).blockingFirst())
        val now = OffsetDateTime.parse("2026-10-04T12:00:00Z")
        assertEquals(setOf(1L, 2L, 3L, 4L, 10L), feedDAO.getAllOutdatedForScope(profile, all, modes, now).blockingFirst().map { it.uid }.toSet())
        feedDAO.setLastUpdatedForSubscription(FeedLastUpdatedEntity(10, 1, now))
        assertEquals(4L, feedDAO.notLoadedCount(profile, all, modes).blockingFirst())
        val group = db.feedGroupDAO().insert(
            FeedGroupEntity(0, "Mixed", org.schabi.newpipe.local.subscription.FeedGroupIcon.WHATS_NEW)
        )
        db.feedGroupDAO().updateSubscriptionsForGroupForProfile(profile, group, listOf(1L, 10L))
        assertEquals(setOf(1L, 2L, 3L, 10L), ids(all, group))
        assertEquals(1L, feedDAO.notLoadedCountForGroup(profile, group, all, modes).blockingFirst())
        assertEquals(listOf(now), feedDAO.oldestSubscriptionUpdate(profile, group, all, modes).blockingFirst())
        assertEquals(setOf(1L), feedDAO.getAllOutdatedForGroupAndScope(profile, group, all, modes, now.minusSeconds(1)).blockingFirst().map { it.uid }.toSet())
    }

    @Test
    fun retiredExtractionCannotBackfillFeedDurationAfterPrivateSessionEnds() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
        val previous = prefs.all[org.schabi.newpipe.local.history.IncognitoMode.KEY] as? Boolean
        val profile = org.schabi.newpipe.profiles.ProfileManager.getActiveProfileId(context)
        val subscription = SubscriptionEntity.from(channelInfo("privacy", "https://example.com/channel/privacy", "Privacy"))
            .apply {
                uid = 80
                profileId = profile
            }
        val stream = stream1.copy(uid = 80, duration = 0, url = "https://example.com/video/privacy")
        subscriptionDAO.insertAll(listOf(subscription))
        streamDAO.insertAll(listOf(stream))
        feedDAO.insertAll(listOf(FeedEntity(80, 80)))
        try {
            org.schabi.newpipe.local.history.IncognitoMode.setEnabled(context, false)
            val old = checkNotNull(org.schabi.newpipe.local.history.ExtractionPrivacyScope.capture(context))
            org.schabi.newpipe.local.history.IncognitoMode.setEnabled(context, true)
            assertNull(org.schabi.newpipe.local.history.ExtractionPrivacyScope.capture(context))
            org.schabi.newpipe.local.history.IncognitoMode.setEnabled(context, false)
            val retiredWrite = org.schabi.newpipe.local.feed.FeedDurationCache.writeIfCurrent(context, db, old, serviceId, stream.url, 120)
            assertEquals(0, retiredWrite)
            assertEquals(0L, streamDAO.getStreamDirect(serviceId, stream.url)?.duration)
            val fresh = checkNotNull(org.schabi.newpipe.local.history.ExtractionPrivacyScope.capture(context))
            val freshWrite = org.schabi.newpipe.local.feed.FeedDurationCache.writeIfCurrent(context, db, fresh, serviceId, stream.url, 120)
            assertEquals(1, freshWrite)
            assertEquals(120L, streamDAO.getStreamDirect(serviceId, stream.url)?.duration)
        } finally {
            org.schabi.newpipe.local.history.IncognitoMode.setEnabled(context, previous == true)
            if (previous == null) prefs.edit().remove(org.schabi.newpipe.local.history.IncognitoMode.KEY).commit()
        }
    }

    @Test
    fun excludedSubscriptionsAreFilteredBeforePaginationOnlyForAllFeed() {
        clearAndFillTables()
        val profile = SubscriptionEntity.DEFAULT_PROFILE_ID
        val groupId = db.feedGroupDAO().insert(
            FeedGroupEntity(0, "Keep visible here", org.schabi.newpipe.local.subscription.FeedGroupIcon.NEWS)
        )
        db.feedGroupDAO().updateSubscriptionsForGroupForProfile(profile, groupId, listOf(4L))
        val modes = SubscriptionEntity.YOUTUBE_MODE_REGULAR
        fun ids(group: Long, excluded: List<Long>, limit: Int = 500): List<Long> = feedDAO.getStreams(
            profile,
            group,
            true,
            true,
            null,
            serviceId,
            modes,
            limit = limit,
            excludedSubscriptions = excluded
        ).blockingGet()!!.map { it.stream.uid }

        val selectedGroupStreams = feedDAO.getMemberships(4L).map { it.streamId }.toSet()
        assertTrue(selectedGroupStreams.isNotEmpty())
        assertTrue(ids(FeedGroupEntity.GROUP_ALL_ID, listOf(4L)).none { it in selectedGroupStreams })
        assertTrue(ids(groupId, listOf(4L)).any { it in selectedGroupStreams })
        assertEquals(1, ids(FeedGroupEntity.GROUP_ALL_ID, listOf(4L), limit = 1).size)
    }

    @Test
    fun thresholdSkipsRecentSubscriptionsButImmediateRefreshIncludesThem() {
        clearAndFillTables()
        val now = OffsetDateTime.parse("2026-10-04T12:00:00Z")
        feedDAO.setLastUpdatedForSubscription(
            FeedLastUpdatedEntity(1, SubscriptionEntity.YOUTUBE_MODE_REGULAR, now.minusSeconds(60))
        )
        feedDAO.setLastUpdatedForSubscription(
            FeedLastUpdatedEntity(2, SubscriptionEntity.YOUTUBE_MODE_REGULAR, now.minusSeconds(600))
        )
        fun eligible(cutoff: OffsetDateTime) = feedDAO.getAllOutdatedForScope(
            SubscriptionEntity.DEFAULT_PROFILE_ID,
            serviceId,
            SubscriptionEntity.YOUTUBE_MODE_REGULAR,
            cutoff
        ).blockingFirst().map { it.uid }.toSet()

        // Never-loaded subscriptions remain eligible even while another channel is fresh.
        assertEquals(setOf(2L, 3L, 4L), eligible(now.minusSeconds(300)))
        assertEquals(setOf(1L, 2L, 3L, 4L), eligible(now))
        assertEquals(setOf(1L, 2L, 3L, 4L), eligible(now.plusSeconds(301).minusSeconds(300)))
    }

    @Test
    fun discoveryAndPublicationSortIndependentlyAndRefreshKeepsFirstDiscovery() {
        clearAndFillTables()
        feedDAO.deleteAll()
        feedDAO.insertAll(listOf(FeedEntity(1, 1, firstDiscoveredAt = 200), FeedEntity(2, 1, firstDiscoveredAt = 100)))
        fun ids(discovery: Boolean) = feedDAO.getStreams(
            SubscriptionEntity.DEFAULT_PROFILE_ID,
            FeedGroupEntity.GROUP_ALL_ID,
            true,
            true,
            null,
            serviceId,
            SubscriptionEntity.YOUTUBE_MODE_REGULAR,
            discovery
        ).blockingGet()!!.map { it.stream.uid }
        assertEquals(listOf(2L, 1L), ids(false))
        assertEquals(listOf(1L, 2L), ids(true))
        feedDAO.insert(FeedEntity(2, 1, firstDiscoveredAt = 300))
        assertEquals(listOf(1L, 2L), ids(true))
        assertEquals(100L, feedDAO.getMemberships(1).single { it.streamId == 2L }.firstDiscoveredAt)
    }

    @Test
    fun undatedPluginUploadsSortAfterPublishedItemsAndKeepLiveAndUpcomingPriority() {
        val pluginId = ServiceList.FIRST_DYNAMIC_PLUGIN_ID + 17
        subscriptionDAO.insert(SubscriptionEntity(uid = 1, serviceId = pluginId, url = "https://example.com/creator", name = "Creator"))
        val published = OffsetDateTime.parse("2026-11-01T12:00:00Z")
        val known = stream1.copy(uid = 10, serviceId = pluginId, url = "https://example.com/known", uploadDate = published)
        val unknown = known.copy(uid = 12, url = "https://example.com/undated", uploadDate = null, textualUploadDate = null)
        streamDAO.insertAll(
            listOf(
                known,
                known.copy(uid = 11, url = "https://example.com/older", uploadDate = published.minusDays(1)),
                unknown,
                unknown.copy(uid = 13, url = "https://example.com/audio", streamType = StreamType.AUDIO_STREAM),
                unknown.copy(uid = 14, url = "https://example.com/live", streamType = StreamType.LIVE_STREAM),
                unknown.copy(uid = 15, url = "https://example.com/upcoming", upcomingStatus = true)
            )
        )
        feedDAO.insertAll(
            listOf(
                FeedEntity(10, 1, firstDiscoveredAt = 100),
                FeedEntity(11, 1, firstDiscoveredAt = 200),
                FeedEntity(12, 1, firstDiscoveredAt = 600),
                FeedEntity(13, 1, firstDiscoveredAt = 500),
                FeedEntity(14, 1, firstDiscoveredAt = 300),
                FeedEntity(15, 1, firstDiscoveredAt = 400)
            )
        )

        assertEquals(listOf(15L, 14L, 10L, 11L, 12L, 13L), feedIds(selectedServiceId = pluginId))
        assertEquals(listOf(15L, 14L, 10L, 11L), feedIds(selectedServiceId = pluginId, limit = 4))
        assertEquals(listOf(12L, 13L), feedIds(selectedServiceId = pluginId, limit = 4, offset = 4))
        assertEquals(listOf(12L, 13L, 15L, 14L, 11L, 10L), feedIds(selectedServiceId = pluginId, sortByDiscovery = true))

        feedDAO.insert(FeedEntity(13, 1, firstDiscoveredAt = 900))
        assertEquals(500L, feedDAO.getMemberships(1).single { it.streamId == 13L }.firstDiscoveredAt)
        assertEquals(listOf(12L, 13L), feedIds(selectedServiceId = pluginId, sortByDiscovery = true, limit = 2))
        assertNull(streamDAO.getStreamDirect(12)!!.uploadDate)
        assertNull(streamDAO.getStreamDirect(13)!!.uploadDate)
    }

    @Test
    fun undatedPluginUploadsCannotCrowdSourceDatedItemsOutOfPublicationPages() {
        val pluginId = ServiceList.FIRST_DYNAMIC_PLUGIN_ID + 18
        subscriptionDAO.insert(SubscriptionEntity(uid = 1, serviceId = pluginId, url = "https://example.com/creator", name = "Creator"))
        val known = stream1.copy(serviceId = pluginId, url = "https://example.com/known")
        val undated = (10L..510L).map { id ->
            known.copy(uid = id, url = "https://example.com/$id", uploadDate = null, textualUploadDate = null)
        }
        streamDAO.insertAll(listOf(known) + undated)
        feedDAO.insertAll((listOf(known) + undated).map { FeedEntity(it.uid, 1, firstDiscoveredAt = it.uid) })

        val first = feedIds(selectedServiceId = pluginId)
        val next = feedIds(selectedServiceId = pluginId, limit = 500, offset = 500)
        assertEquals(500, first.size)
        assertEquals(listOf(1L) + (510L downTo 12L), first)
        assertEquals(listOf(11L, 10L), next)
        assertTrue(first.toSet().intersect(next.toSet()).isEmpty())
        assertEquals((510L downTo 11L).toList(), feedIds(selectedServiceId = pluginId, sortByDiscovery = true))
    }

    @Test
    fun laterSourceDateChangesPublicationOrderWithoutResettingPluginDiscovery() {
        val pluginId = ServiceList.FIRST_DYNAMIC_PLUGIN_ID + 19
        subscriptionDAO.insert(SubscriptionEntity(uid = 1, serviceId = pluginId, url = "https://example.com/creator", name = "Creator"))
        val known = stream1.copy(serviceId = pluginId, url = "https://example.com/known")
        val unknown = known.copy(uid = 2, url = "https://example.com/unknown", uploadDate = null, textualUploadDate = null)
        streamDAO.insertAll(listOf(known, unknown))
        feedDAO.insertAll(listOf(FeedEntity(1, 1, firstDiscoveredAt = 100), FeedEntity(2, 1, firstDiscoveredAt = 200)))
        assertEquals(listOf(1L, 2L), feedIds(selectedServiceId = pluginId))

        val sourceDate = known.uploadDate!!.plusDays(1)
        streamDAO.upsert(unknown.copy(uid = 0, uploadDate = sourceDate, textualUploadDate = "2023-01-02", isUploadDateApproximation = false))
        assertEquals(listOf(2L, 1L), feedIds(selectedServiceId = pluginId))
        streamDAO.upsert(unknown.copy(uid = 0))
        feedDAO.insert(FeedEntity(2, 1, firstDiscoveredAt = 900))
        val restored = streamDAO.getStreamDirect(2)!!
        assertEquals(sourceDate, restored.uploadDate)
        assertEquals("2023-01-02", restored.textualUploadDate)
        assertEquals(200L, feedDAO.getMemberships(1).single { it.streamId == 2L }.firstDiscoveredAt)
        assertEquals(listOf(2L, 1L), feedIds(selectedServiceId = pluginId, sortByDiscovery = true))
    }

    @Test
    fun undatedRetentionUsesMembershipDiscoveryAndKeepsSharedSubscriptionsAndProfilesIsolated() {
        val pluginId = ServiceList.FIRST_DYNAMIC_PLUGIN_ID + 20
        val profile = SubscriptionEntity.DEFAULT_PROFILE_ID
        val otherProfile = "11111111-1111-1111-1111-111111111111"
        val cutoff = OffsetDateTime.parse("2026-11-01T00:00:00Z")
        fun discovered(daysBefore: Long) = cutoff.minusDays(daysBefore).toInstant().toEpochMilli()
        subscriptionDAO.insertAll(
            listOf(
                SubscriptionEntity(uid = 1, serviceId = pluginId, url = "https://example.com/first", name = "First"),
                SubscriptionEntity(uid = 2, serviceId = pluginId, url = "https://example.com/second", name = "Second"),
                SubscriptionEntity(uid = 3, serviceId = pluginId, url = "https://example.com/private", name = "Private", profileId = otherProfile)
            )
        )
        val unknown = stream1.copy(uid = 10, serviceId = pluginId, url = "https://example.com/shared", uploadDate = null, textualUploadDate = null)
        val dated = unknown.copy(uid = 12, url = "https://example.com/dated", uploadDate = cutoff.minusDays(40), textualUploadDate = "2026-09-22")
        streamDAO.insertAll(
            listOf(
                unknown,
                unknown.copy(uid = 11, url = "https://example.com/audio", streamType = StreamType.AUDIO_STREAM),
                dated,
                unknown.copy(uid = 13, url = "https://example.com/live", streamType = StreamType.LIVE_STREAM),
                unknown.copy(uid = 14, url = "https://example.com/upcoming", upcomingStatus = true),
                unknown.copy(uid = 15, url = "https://example.com/live-audio", streamType = StreamType.AUDIO_LIVE_STREAM),
                unknown.copy(uid = 16, url = "https://example.com/recent")
            )
        )
        feedDAO.insertAll(
            listOf(
                FeedEntity(10, 1, firstDiscoveredAt = discovered(60)),
                FeedEntity(11, 1, firstDiscoveredAt = discovered(40)),
                FeedEntity(12, 1, firstDiscoveredAt = discovered(-1)),
                FeedEntity(13, 1, firstDiscoveredAt = discovered(90)),
                FeedEntity(14, 1, firstDiscoveredAt = discovered(90)),
                FeedEntity(15, 1, firstDiscoveredAt = discovered(90)),
                FeedEntity(16, 1, firstDiscoveredAt = discovered(-1)),
                FeedEntity(10, 2, firstDiscoveredAt = discovered(60)),
                FeedEntity(10, 3, firstDiscoveredAt = discovered(60)),
                FeedEntity(11, 3, firstDiscoveredAt = discovered(40)),
                FeedEntity(12, 3, firstDiscoveredAt = discovered(90))
            )
        )
        fun memberships(subscription: Long) = feedDAO.getMemberships(subscription).map { it.streamId }.toSet()

        feedDAO.unlinkStreamsOlderThanForProfile(profile, cutoff)
        assertEquals(setOf(13L, 14L, 15L, 16L), memberships(1))
        // The shared stream is the only/latest reference in this other subscription.
        assertEquals(setOf(10L), memberships(2))
        assertEquals(setOf(10L, 11L, 12L), memberships(3))

        feedDAO.unlinkStreamsOlderThan(cutoff)
        assertEquals(setOf(13L, 14L, 15L, 16L), memberships(1))
        assertEquals(setOf(10L), memberships(2))
        // Both rows tied at the latest effective timestamp remain, even when both are old.
        assertEquals(setOf(11L, 12L), memberships(3))
        assertEquals(discovered(60), feedDAO.getMemberships(2).single().firstDiscoveredAt)
        assertNull(streamDAO.getStreamDirect(10)!!.uploadDate)
        assertEquals(dated.uploadDate, streamDAO.getStreamDirect(12)!!.uploadDate)
    }

    @Test
    fun streamUpsertKeepsKnownShortFormClassification() {
        val identifiedShort = stream1.copy(
            uid = 0,
            url = "https://youtube.com/watch?v=short-metadata",
            duration = 60,
            isShortFormContent = true
        )
        streamDAO.upsert(identifiedShort)

        streamDAO.upsert(
            identifiedShort.copy(
                uid = 0,
                isShortFormContent = false
            )
        )

        assertTrue(
            streamDAO.getStreamDirect(serviceId, identifiedShort.url)!!.isShortFormContent
        )
    }

    @Test
    fun testUnlinkStreamsOlderThan_KeepOne() {
        setupUnlinkDelete("2023-08-15T00:00:00Z")
        val streams = feedDAO.getStreams(
            SubscriptionEntity.DEFAULT_PROFILE_ID,
            FeedGroupEntity.GROUP_ALL_ID,
            includePlayed = true,
            includePartiallyPlayed = true,
            uploadDateBefore = null,
            serviceId = serviceId,
            youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_REGULAR
        )
            .blockingGet()
        val allowedStreams = listOf(stream3, stream5, stream6, stream7)
        assertEqual(streams, allowedStreams)
    }

    @Test
    fun testUnlinkStreamsOlderThan_KeepMultiple() {
        setupUnlinkDelete("2023-08-01T00:00:00Z")
        val streams = feedDAO.getStreams(
            SubscriptionEntity.DEFAULT_PROFILE_ID,
            FeedGroupEntity.GROUP_ALL_ID,
            includePlayed = true,
            includePartiallyPlayed = true,
            uploadDateBefore = null,
            serviceId = serviceId,
            youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_REGULAR
        )
            .blockingGet()
        val allowedStreams = listOf(stream3, stream4, stream5, stream6, stream7)
        assertEqual(streams, allowedStreams)
    }

    @Test
    fun youtubeMusicFeedOnlyIncludesMusicMemberships() {
        clearAndFillTables()
        val musicChannel = subscriptionDAO.getSubscriptionDirect(
            serviceId,
            "https://youtube.com/channel/1"
        )!!
        musicChannel.youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_MUSIC
        subscriptionDAO.update(musicChannel)
        feedDAO.deleteAll()
        feedDAO.insertAll(
            listOf(
                FeedEntity(1, 1, SubscriptionEntity.YOUTUBE_MODE_MUSIC),
                FeedEntity(2, 1, SubscriptionEntity.YOUTUBE_MODE_MUSIC),
                FeedEntity(3, 1, SubscriptionEntity.YOUTUBE_MODE_MUSIC)
            )
        )

        val streams = feedDAO.getStreams(
            SubscriptionEntity.DEFAULT_PROFILE_ID,
            FeedGroupEntity.GROUP_ALL_ID,
            includePlayed = true,
            includePartiallyPlayed = true,
            uploadDateBefore = null,
            serviceId = serviceId,
            youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_MUSIC
        ).blockingGet()

        assertEqual(streams, listOf(stream1, stream2, stream3))
    }

    @Test
    fun youtubeAndYoutubeMusicHaveIndependentRefreshTimes() {
        clearAndFillTables()
        val sharedChannel = subscriptionDAO.getSubscriptionDirect(
            serviceId,
            "https://youtube.com/channel/1"
        )!!
        sharedChannel.youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_ALL
        subscriptionDAO.update(sharedChannel)
        val regularUpdate = OffsetDateTime.parse("2023-09-01T00:00:00Z")
        val musicUpdate = OffsetDateTime.parse("2023-09-02T00:00:00Z")
        feedDAO.setLastUpdatedForSubscription(
            FeedLastUpdatedEntity(
                sharedChannel.uid,
                SubscriptionEntity.YOUTUBE_MODE_REGULAR,
                regularUpdate
            )
        )
        feedDAO.setLastUpdatedForSubscription(
            FeedLastUpdatedEntity(
                sharedChannel.uid,
                SubscriptionEntity.YOUTUBE_MODE_MUSIC,
                musicUpdate
            )
        )

        assertEquals(
            regularUpdate,
            feedDAO.oldestSubscriptionUpdateFromAll(
                SubscriptionEntity.DEFAULT_PROFILE_ID,
                serviceId,
                SubscriptionEntity.YOUTUBE_MODE_REGULAR
            ).blockingFirst().first()
        )
        assertEquals(
            musicUpdate,
            feedDAO.oldestSubscriptionUpdateFromAll(
                SubscriptionEntity.DEFAULT_PROFILE_ID,
                serviceId,
                SubscriptionEntity.YOUTUBE_MODE_MUSIC
            ).blockingFirst().first()
        )
    }

    @Test
    fun feedOnlyIncludesSelectedService() {
        db.clearAllTables()
        val otherServiceId = ServiceList.SoundCloud.serviceId
        val youtubeSubscription = SubscriptionEntity(
            uid = 1,
            serviceId = serviceId,
            url = "https://youtube.com/channel/1",
            name = "YouTube channel"
        )
        val soundCloudSubscription = SubscriptionEntity(
            uid = 2,
            serviceId = otherServiceId,
            url = "https://soundcloud.com/channel-2",
            name = "SoundCloud channel"
        )
        val soundCloudStream = StreamEntity(
            8,
            otherServiceId,
            "https://soundcloud.com/channel-2/stream",
            "SoundCloud stream",
            StreamType.AUDIO_STREAM,
            1000,
            "SoundCloud channel",
            "https://soundcloud.com/channel-2",
            "",
            100,
            "2023-09-02",
            OffsetDateTime.parse("2023-09-02T00:00:00Z")
        )
        subscriptionDAO.insertAll(listOf(youtubeSubscription, soundCloudSubscription))
        streamDAO.insertAll(listOf(stream1, soundCloudStream))
        feedDAO.insertAll(listOf(FeedEntity(1, 1), FeedEntity(8, 2)))

        val youtubeStreams = feedDAO.getStreams(
            SubscriptionEntity.DEFAULT_PROFILE_ID,
            FeedGroupEntity.GROUP_ALL_ID,
            includePlayed = true,
            includePartiallyPlayed = true,
            uploadDateBefore = null,
            serviceId = serviceId,
            youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_REGULAR
        ).blockingGet()
        val soundCloudStreams = feedDAO.getStreams(
            SubscriptionEntity.DEFAULT_PROFILE_ID,
            FeedGroupEntity.GROUP_ALL_ID,
            includePlayed = true,
            includePartiallyPlayed = true,
            uploadDateBefore = null,
            serviceId = otherServiceId,
            youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_REGULAR
        ).blockingGet()

        assertEqual(youtubeStreams, listOf(stream1))
        assertEqual(soundCloudStreams, listOf(soundCloudStream))
    }

    @Test
    fun cachedUndatedShortsSortAfterPublishedVideosButRemainDiscoverable() {
        clearAndFillTables()
        feedDAO.deleteAll()
        val fallback = OffsetDateTime.parse("2026-09-30T12:00:00Z")
        val unknown = stream1.copy(
            uid = 10,
            url = "https://youtube.com/shorts/unknown",
            textualUploadDate = null,
            uploadDate = fallback,
            isUploadDateApproximation = true
        )
        val olderUnknown = unknown.copy(uid = 11, url = "https://youtube.com/watch?v=legacy", uploadDate = fallback.minusSeconds(1))
        val relative = stream2.copy(
            uid = 12,
            url = "https://youtube.com/shorts/relative",
            textualUploadDate = "2 days ago",
            uploadDate = fallback.minusDays(2),
            isUploadDateApproximation = true
        )
        // Exact source dates without text must not be confused with a fallback.
        val exact = stream2.copy(
            uid = 13,
            url = "https://youtube.com/shorts/exact",
            textualUploadDate = null,
            uploadDate = fallback.minusDays(1),
            isUploadDateApproximation = false
        )
        val live = stream3.copy(uid = 14, url = "https://youtube.com/watch?v=live", uploadDate = null)
        streamDAO.insertAll(listOf(unknown, olderUnknown, relative, exact, live))
        feedDAO.insertAll(
            listOf(
                FeedEntity(10, 1, firstDiscoveredAt = 500),
                FeedEntity(11, 1, firstDiscoveredAt = 400),
                FeedEntity(12, 1, firstDiscoveredAt = 300),
                FeedEntity(13, 1, firstDiscoveredAt = 200),
                FeedEntity(14, 1, firstDiscoveredAt = 100)
            )
        )
        assertEquals(listOf(14L, 13L, 12L, 10L, 11L), feedIds())
        assertEquals(listOf(10L, 11L, 12L, 13L, 14L), feedIds(sortByDiscovery = true))

        // A subsequent refresh neither promotes existing Shorts nor resets discovery time.
        streamDAO.upsert(unknown.copy(uid = 0, uploadDate = fallback.plusDays(1)))
        feedDAO.insert(FeedEntity(10, 1, firstDiscoveredAt = 600))
        assertEquals(fallback, streamDAO.getStreamDirect(10)!!.uploadDate)
        assertEquals(500L, feedDAO.getMemberships(1).single { it.streamId == 10L }.firstDiscoveredAt)
        assertEquals(listOf(14L, 13L, 12L, 10L, 11L), feedIds())
    }

    @Test
    fun sourceRelativeDateReplacesSyntheticDateAndSurvivesLaterUndatedRefresh() {
        clearAndFillTables()
        feedDAO.deleteAll()
        val fallback = stream1.copy(
            uid = 10,
            url = "https://youtube.com/shorts/fallback",
            textualUploadDate = null,
            uploadDate = OffsetDateTime.parse("2026-09-30T12:00:00Z"),
            isUploadDateApproximation = true
        )
        streamDAO.insert(fallback)
        feedDAO.insertAll(listOf(FeedEntity(10, 1), FeedEntity(2, 1)))
        assertTrue(streamDAO.getStreamDirect(10)!!.hasSyntheticUploadDate)
        assertEquals(listOf(2L, 10L), feedIds())

        val sourceDate = fallback.uploadDate!!.minusDays(30)
        streamDAO.upsert(fallback.copy(uid = 0, uploadDate = sourceDate, textualUploadDate = "1 month ago"))
        val corrected = streamDAO.getStreamDirect(10)!!
        assertFalse(corrected.hasSyntheticUploadDate)
        assertEquals(sourceDate, corrected.uploadDate)
        assertEquals("1 month ago", corrected.textualUploadDate)
        assertEquals(listOf(10L, 2L), feedIds())

        streamDAO.upsert(fallback.copy(uid = 0, uploadDate = fallback.uploadDate!!.plusDays(1)))
        assertEquals(sourceDate, streamDAO.getStreamDirect(10)!!.uploadDate)
        assertEquals("1 month ago", streamDAO.getStreamDirect(10)!!.textualUploadDate)

        val exactDate = sourceDate.minusHours(1)
        streamDAO.upsert(fallback.copy(uid = 0, uploadDate = exactDate, isUploadDateApproximation = false))
        streamDAO.upsert(fallback.copy(uid = 0, uploadDate = sourceDate, textualUploadDate = "1 month ago"))
        assertEquals(exactDate, streamDAO.getStreamDirect(10)!!.uploadDate)
        assertFalse(streamDAO.getStreamDirect(10)!!.hasSyntheticUploadDate)
    }

    @Test
    fun publicationLimitPrioritizesSourceDatesWhileDiscoveryKeepsUndatedShorts() {
        clearAndFillTables()
        feedDAO.deleteAll()
        val recent = OffsetDateTime.parse("2026-09-30T12:00:00Z")
        val streams = (10L..510L).map { id ->
            stream1.copy(
                uid = id,
                url = "https://youtube.com/watch?v=$id",
                uploadDate = recent.minusSeconds(id),
                isUploadDateApproximation = false
            )
        }
        streamDAO.insertAll(streams)
        val undated = stream1.copy(
            uid = 600,
            url = "https://youtube.com/shorts/undated",
            uploadDate = recent,
            textualUploadDate = null,
            isUploadDateApproximation = true
        )
        streamDAO.insert(undated)
        feedDAO.insertAll((streams + undated).map { FeedEntity(it.uid, 1, firstDiscoveredAt = it.uid) })

        val ids = feedIds()
        assertEquals(500, ids.size)
        assertEquals(10L, ids.first())
        assertEquals(509L, ids.last())
        assertFalse(ids.contains(600L))
        val discovered = feedIds(sortByDiscovery = true)
        assertEquals(500, discovered.size)
        assertEquals(600L, discovered.first())
        val nextPage = feedIds(limit = 100, offset = 500)
        assertEquals(listOf(510L, 600L), nextPage)
        assertTrue(ids.toSet().intersect(nextPage.toSet()).isEmpty())
    }

    @Test
    fun syntheticShortsCannotCrowdPublishedVideosOutOfTheFeed() {
        clearAndFillTables()
        feedDAO.deleteAll()
        val recent = OffsetDateTime.parse("2026-09-30T12:00:00Z")
        val shorts = (100L..599L).map { id ->
            stream1.copy(
                uid = id,
                url = "https://youtube.com/shorts/$id",
                uploadDate = recent.minusSeconds(id),
                textualUploadDate = if (id % 2L == 0L) null else " \t\n",
                isUploadDateApproximation = true,
                isShortFormContent = true
            )
        }
        val exact = stream1.copy(uploadDate = recent.minusDays(1), textualUploadDate = null, isUploadDateApproximation = false)
        val relative = stream2.copy(uploadDate = recent.minusDays(2), textualUploadDate = "2 days ago", isUploadDateApproximation = true)
        val live = stream3.copy(uploadDate = null)
        val older = stream4.copy(uploadDate = recent.minusDays(30))
        val published = listOf(exact, relative, live, older)
        streamDAO.update(published)
        streamDAO.insertAll(shorts)
        feedDAO.insertAll((published + shorts).map { FeedEntity(it.uid, 1, firstDiscoveredAt = it.uid) })

        val ids = feedIds()
        assertEquals(500, ids.size)
        assertEquals(listOf(3L, 1L, 2L, 4L), ids.take(4))
        assertEquals((100L..595L).toList(), ids.drop(4))

        // Explicit discovery sorting still selects the newest discoveries, including Shorts.
        assertEquals((599L downTo 100L).toList(), feedIds(sortByDiscovery = true))
    }

    @Test
    fun mostViewedOrderingPrecedesPaginationAndKeepsTiedPagesDisjoint() {
        clearAndFillTables()
        feedDAO.deleteAll()
        val published = OffsetDateTime.parse("2026-09-30T12:00:00Z")
        val streams = (10L..610L).map { id ->
            stream1.copy(
                uid = id,
                url = "https://youtube.com/watch?v=$id",
                viewCount = if (id == 610L) 1_000_000 else 20,
                uploadDate = if (id == 610L) published.minusYears(1) else published
            )
        }
        streamDAO.insertAll(streams)
        feedDAO.insertAll(streams.map { FeedEntity(it.uid, 1) })
        // Duplicate subscription membership must not duplicate a ranked video or shift a page.
        feedDAO.insert(FeedEntity(610, 2))

        assertFalse(feedIds().contains(610L))
        val first = feedIds(sortByViews = true)
        val second = feedIds(sortByViews = true, limit = 500, offset = 500)
        assertEquals(500, first.size)
        assertEquals(610L, first.first())
        assertEquals(listOf(610L) + (609L downTo 10L), first + second)
        assertTrue(first.toSet().intersect(second.toSet()).isEmpty())
        assertEquals(first, feedIds(sortByViews = true))
    }

    @Test
    fun mostViewedTreatsZeroAsKnownAndAllMissingCountsAsOneStableBucket() {
        clearAndFillTables()
        feedDAO.deleteAll()
        val published = OffsetDateTime.parse("2026-09-30T12:00:00Z")
        val streams = listOf(
            stream1.copy(viewCount = null, uploadDate = published.plusDays(4)),
            stream2.copy(viewCount = -1, uploadDate = published.plusDays(2)),
            stream3.copy(viewCount = -999, uploadDate = published.plusDays(3)),
            stream4.copy(viewCount = 0, uploadDate = published.minusYears(1)),
            stream5.copy(viewCount = 10, uploadDate = published, uploader = "Tie"),
            stream6.copy(viewCount = 10, uploadDate = published, uploader = "Tie"),
            stream7.copy(viewCount = -1, uploadDate = published.plusDays(5), streamType = StreamType.AUDIO_STREAM)
        )
        streamDAO.update(streams)
        feedDAO.insertAll(streams.map { FeedEntity(it.uid, 1) })

        assertEquals(listOf(6L, 5L, 4L, 7L, 1L, 3L, 2L), feedIds(sortByViews = true))
        assertEquals(streams.map { it.uid }.toSet(), feedIds(sortByViews = true).toSet())
    }

    @Test
    fun mostViewedKeepsProfileGroupVisibilityAndExclusionsAheadOfTheLimit() {
        clearAndFillTables()
        feedDAO.deleteAll()
        val now = OffsetDateTime.now()
        val otherProfile = "11111111-1111-1111-1111-111111111111"
        subscriptionDAO.insertAll(
            listOf(
                SubscriptionEntity(uid = 20, serviceId = serviceId, url = "https://example.com/private", name = "Private", profileId = otherProfile),
                SubscriptionEntity(uid = 21, serviceId = 1, url = "https://example.com/other", name = "Other service")
            )
        )
        streamDAO.update(allStreams.map { it.copy(viewCount = it.uid * 10) })
        val extra = (8L..13L).map { id ->
            stream1.copy(
                uid = id,
                url = "https://example.com/$id",
                serviceId = if (id == 9L) 1 else serviceId,
                viewCount = if (id == 9L) 100_000 else id * 1_000,
                uploadDate = if (id == 10L) now.plusDays(1) else now.minusDays(1)
            )
        }
        streamDAO.insertAll(extra)
        feedDAO.insertAll(
            listOf(
                FeedEntity(1, 1), FeedEntity(2, 1), FeedEntity(3, 1),
                FeedEntity(4, 2), FeedEntity(5, 2), FeedEntity(6, 3), FeedEntity(7, 4),
                FeedEntity(8, 20), FeedEntity(9, 21), FeedEntity(10, 1),
                FeedEntity(11, 1, youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_MUSIC),
                FeedEntity(12, 1), FeedEntity(13, 1)
            )
        )
        db.streamHistoryDAO().insertAll(listOf(StreamHistoryEntity(12, now, 1), StreamHistoryEntity(13, now, 1)))
        db.streamStateDAO().insertAll(listOf(StreamStateEntity(12, 500_000), StreamStateEntity(13, 1_000_000)))
        val group = db.feedGroupDAO().insert(
            FeedGroupEntity(0, "Excluded only from All", org.schabi.newpipe.local.subscription.FeedGroupIcon.NEWS)
        )
        db.feedGroupDAO().updateSubscriptionsForGroupForProfile(SubscriptionEntity.DEFAULT_PROFILE_ID, group, listOf(2L))
        fun ids(profile: String = SubscriptionEntity.DEFAULT_PROFILE_ID, groupId: Long = FeedGroupEntity.GROUP_ALL_ID, service: Int = serviceId, limit: Int = 500) = feedDAO.getStreams(
            profile, groupId, false, false, now, service, SubscriptionEntity.YOUTUBE_MODE_REGULAR,
            limit = limit, excludedSubscriptions = listOf(2L), sortByViews = true
        ).blockingGet()!!.map { it.stream.uid }

        assertEquals(listOf(7L, 6L, 3L, 2L, 1L), ids())
        assertEquals(listOf(7L), ids(limit = 1))
        assertEquals(listOf(5L, 4L), ids(groupId = group))
        assertEquals(listOf(8L), ids(profile = otherProfile))
        assertEquals(listOf(9L), ids(service = -1, limit = 1))
    }

    @Test
    fun completedProgressWithoutHistoryObeysWatchedFilter() {
        clearAndFillTables()
        val profile = SubscriptionEntity.DEFAULT_PROFILE_ID
        fun visible() = feedDAO.getStreams(
            profile,
            FeedGroupEntity.GROUP_ALL_ID,
            false,
            true,
            null,
            serviceId,
            SubscriptionEntity.YOUTUBE_MODE_REGULAR
        ).blockingGet()!!.map { it.stream.uid }

        assertTrue(1L in visible())
        db.streamStateDAO().upsert(StreamStateEntity(1, 1_000_000, profile))
        assertFalse(1L in visible())
        assertNull(db.streamHistoryDAO().getLatestEntryForProfile(profile, 1))
        assertTrue(1L in feedIds())
        db.streamStateDAO().deleteStateForProfile(profile, 1)
        assertTrue(1L in visible())
    }

    @Test
    fun playlistRefreshDatesDistinguishMissingMembershipsFromNeverRefreshed() {
        val profile = SubscriptionEntity.DEFAULT_PROFILE_ID
        val group = db.feedGroupDAO().insert(
            FeedGroupEntity(0, "Refresh coverage", org.schabi.newpipe.local.subscription.FeedGroupIcon.WHATS_NEW)
        )
        fun bookmark(url: String, service: Int) = db.playlistRemoteDAO().insert(
            org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity(
                serviceId = service,
                orderingName = url,
                url = url,
                thumbnailUrl = null,
                uploader = null,
                streamCount = 0,
                profileId = profile
            )
        )
        val first = bookmark("https://example.com/first", serviceId)
        val second = bookmark("https://example.com/second", serviceId)
        val other = bookmark("https://example.com/other", ServiceList.SoundCloud.serviceId)
        val dao = db.remotePlaylistFeedDAO()
        fun dates(service: Int = serviceId, owner: String = profile) = dao.oldestUpdate(owner, group, service).blockingFirst()
        fun status(service: Int = serviceId, owner: String = profile) = dao.status(owner, group, service).blockingFirst()
        assertEquals(GroupPlaylistStatus(), status())
        assertTrue(dates().isEmpty())
        assertTrue(db.feedGroupDAO().updateRemotePlaylistsForGroupForProfile(profile, group, listOf(first, second, other)))
        assertEquals(listOf<OffsetDateTime?>(null), dates())
        assertEquals(GroupPlaylistStatus(2, 1), status())
        assertEquals(GroupPlaylistStatus(3, 0), status(-1))
        assertEquals(GroupPlaylistStatus(), status(owner = "other-profile"))
        val now = OffsetDateTime.parse("2026-12-14T00:00:00Z")
        dao.setUpdated(org.schabi.newpipe.database.feed.model.RemotePlaylistFeedUpdatedEntity(first, now))
        assertEquals(listOf<OffsetDateTime?>(null), dates())
        dao.setUpdated(org.schabi.newpipe.database.feed.model.RemotePlaylistFeedUpdatedEntity(second, now.minusDays(1)))
        assertEquals(GroupPlaylistStatus(0, 1), status())
        assertEquals(GroupPlaylistStatus(1, 0), status(-1))
        assertEquals(listOf(now.minusDays(1)), dates())
        assertEquals(listOf<OffsetDateTime?>(null), dates(-1))
        assertTrue(dates(owner = "other-profile").isEmpty())
        assertTrue(db.feedGroupDAO().updateRemotePlaylistsForGroupForProfile(profile, group, emptyList()))
        assertTrue(dates().isEmpty())
        assertEquals(GroupPlaylistStatus(), status())
    }

    @Test
    fun largeGroupMembershipReplacementKeepsOnlyOwnedChannelsAndPreservesPlaylists() {
        val profile = SubscriptionEntity.DEFAULT_PROFILE_ID
        val otherProfile = "other-profile"
        val groups = db.feedGroupDAO()
        val groupId = groups.insert(
            FeedGroupEntity(0, "Large", org.schabi.newpipe.local.subscription.FeedGroupIcon.NEWS)
        )
        val otherGroup = groups.insert(
            FeedGroupEntity(0, "Independent", org.schabi.newpipe.local.subscription.FeedGroupIcon.NEWS)
        )
        val selected = (1L..1200L).toList()
        val stale = 1201L
        val foreign = 1202L
        subscriptionDAO.insertAll(
            (selected + stale + foreign).map { id ->
                SubscriptionEntity(
                    uid = id,
                    serviceId = serviceId,
                    url = "https://example.com/channel/$id",
                    profileId = if (id == foreign) otherProfile else profile
                )
            }
        )
        val playlist = db.playlistRemoteDAO().insert(
            org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity(
                serviceId = serviceId,
                orderingName = "Playlist",
                url = "https://example.com/playlist",
                thumbnailUrl = null,
                uploader = null,
                streamCount = 1,
                profileId = profile
            )
        )
        assertTrue(groups.updateRemotePlaylistsForGroupForProfile(profile, groupId, listOf(playlist)))
        groups.updateSubscriptionsForGroupForProfile(profile, groupId, listOf(stale))
        groups.updateSubscriptionsForGroupForProfile(profile, otherGroup, listOf(stale))

        groups.updateSubscriptionsForGroupForProfile(
            profile,
            groupId,
            selected + foreign + selected.first() + 9999L
        )
        assertEquals(selected.toSet(), groups.getSubscriptionIdsForDirectForProfile(profile, groupId).toSet())
        assertEquals(listOf(stale), groups.getSubscriptionIdsForDirectForProfile(profile, otherGroup))
        assertEquals(listOf(playlist), groups.getRemotePlaylistIdsForGroupForProfile(profile, groupId))

        groups.updateSubscriptionsForGroupForProfile(profile, groupId, emptyList())
        assertTrue(groups.getSubscriptionIdsForDirectForProfile(profile, groupId).isEmpty())
        assertEquals(listOf(playlist), groups.getRemotePlaylistIdsForGroupForProfile(profile, groupId))
    }

    @Test
    fun mixedGroupDeduplicatesAndSortsBeforePagination() {
        clearAndFillTables()
        val profile = SubscriptionEntity.DEFAULT_PROFILE_ID
        val groupId = db.feedGroupDAO().insert(
            FeedGroupEntity(0, "Podcasts", org.schabi.newpipe.local.subscription.FeedGroupIcon.WHATS_NEW)
        )
        db.feedGroupDAO().updateSubscriptionsForGroupForProfile(profile, groupId, listOf(1L))
        val playlistId = db.playlistRemoteDAO().insert(
            org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity(
                serviceId = serviceId,
                orderingName = "Episodes",
                url = "https://example.com/playlist",
                thumbnailUrl = null,
                uploader = null,
                streamCount = 2,
                profileId = profile
            )
        )
        assertTrue(db.feedGroupDAO().updateRemotePlaylistsForGroupForProfile(profile, groupId, listOf(playlistId)))
        fun ids(owner: String, group: Long, offset: Int) = feedDAO.getStreams(
            owner, group, true, true, null, serviceId,
            SubscriptionEntity.YOUTUBE_MODE_REGULAR, limit = 2, offset = offset
        ).blockingGet()!!.map { it.stream.uid }
        // Saving membership alone leaves only the channel cache until the group is refreshed.
        assertEquals(listOf(3L, 2L), ids(profile, groupId, 0))
        assertEquals(1, db.remotePlaylistFeedDAO().status(profile, groupId, serviceId).blockingFirst().pending)
        db.remotePlaylistFeedDAO().insertItems(
            listOf(
                org.schabi.newpipe.database.feed.model.RemotePlaylistFeedEntity(playlistId, 2, 100),
                org.schabi.newpipe.database.feed.model.RemotePlaylistFeedEntity(playlistId, 5, 101)
            )
        )
        assertEquals(listOf(5L, 3L), ids(profile, groupId, 0))
        assertEquals(listOf(2L, 1L), ids(profile, groupId, 2))
        assertTrue(ids("other-profile", groupId, 0).isEmpty())
        db.feedGroupDAO().updateSubscriptionsForGroupForProfile(profile, groupId, emptyList())
        assertEquals(listOf(5L, 2L), ids(profile, groupId, 0))
    }

    @Test
    fun mixedGroupWatchCandidatesRespectCutoffAndFrozenIds() {
        clearAndFillTables()
        val profile = SubscriptionEntity.DEFAULT_PROFILE_ID
        val groupId = db.feedGroupDAO().insert(
            FeedGroupEntity(0, "Cached videos", org.schabi.newpipe.local.subscription.FeedGroupIcon.WHATS_NEW)
        )
        db.feedGroupDAO().updateSubscriptionsForGroupForProfile(profile, groupId, listOf(1L))
        val playlistId = db.playlistRemoteDAO().insert(
            org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity(
                serviceId = serviceId,
                orderingName = "Episodes",
                url = "https://example.com/watch-playlist",
                thumbnailUrl = null,
                uploader = null,
                streamCount = 6,
                profileId = profile
            )
        )
        assertTrue(db.feedGroupDAO().updateRemotePlaylistsForGroupForProfile(profile, groupId, listOf(playlistId)))
        val cutoff = OffsetDateTime.parse("2026-12-01T00:00:00Z").toInstant().toEpochMilli()
        feedDAO.deleteAll()
        feedDAO.insertAll(
            listOf(
                FeedEntity(1, 1, firstDiscoveredAt = cutoff - 1),
                FeedEntity(2, 1, firstDiscoveredAt = cutoff - 1)
            )
        )
        val playlistFeed = db.remotePlaylistFeedDAO()
        playlistFeed.insertItems(
            listOf(
                org.schabi.newpipe.database.feed.model.RemotePlaylistFeedEntity(playlistId, 2, cutoff - 1),
                org.schabi.newpipe.database.feed.model.RemotePlaylistFeedEntity(playlistId, 3, cutoff - 1),
                org.schabi.newpipe.database.feed.model.RemotePlaylistFeedEntity(playlistId, 4, cutoff - 1),
                org.schabi.newpipe.database.feed.model.RemotePlaylistFeedEntity(playlistId, 5, cutoff),
                org.schabi.newpipe.database.feed.model.RemotePlaylistFeedEntity(playlistId, 6, cutoff + 1)
            )
        )
        db.streamStateDAO().upsert(StreamStateEntity(4, 1_000_000, profile))
        fun candidates(owner: String = profile, frozen: List<Long>? = null, service: Int = serviceId) = feedDAO.getGroupWatchCandidates(
            owner,
            groupId,
            cutoff,
            service,
            SubscriptionEntity.YOUTUBE_MODE_REGULAR,
            restrictIds = frozen != null,
            streamIds = frozen ?: listOf(-1L)
        ).map { it.streamId }

        val preview = candidates()
        // Duplicated channel/playlist video counts once; live, completed and later videos are excluded.
        assertEquals(listOf(1L, 2L, 5L), preview)
        assertTrue(candidates(owner = "other-profile").isEmpty())
        assertTrue(candidates(service = serviceId + 1).isEmpty())
        playlistFeed.insertItems(
            listOf(org.schabi.newpipe.database.feed.model.RemotePlaylistFeedEntity(playlistId, 7, cutoff - 1))
        )
        assertEquals(listOf(1L, 2L, 5L, 7L), candidates())
        assertEquals(preview, candidates(frozen = preview))
        db.feedGroupDAO().updateRemotePlaylistsForGroupForProfile(profile, groupId, emptyList())
        assertEquals(listOf(1L, 2L), candidates(frozen = preview))
    }

    private fun feedIds(
        sortByDiscovery: Boolean = false,
        limit: Int = 500,
        offset: Int = 0,
        sortByViews: Boolean = false,
        selectedServiceId: Int = serviceId
    ) = feedDAO.getStreams(
        SubscriptionEntity.DEFAULT_PROFILE_ID,
        FeedGroupEntity.GROUP_ALL_ID,
        includePlayed = true,
        includePartiallyPlayed = true,
        uploadDateBefore = null,
        serviceId = selectedServiceId,
        youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_REGULAR,
        sortByDiscovery = sortByDiscovery,
        limit = limit,
        offset = offset,
        sortByViews = sortByViews
    ).blockingGet()!!.map { it.stream.uid }

    private fun assertEqual(streams: List<StreamWithState>?, allowedStreams: List<StreamEntity>) {
        assertNotNull(streams)
        assertEquals(
            allowedStreams,
            streams!!
                .map { it.stream }
                .sortedBy { it.uid }
                .toList()
        )
    }

    private fun setupUnlinkDelete(time: String) {
        clearAndFillTables()
        Single.fromCallable {
            feedDAO.unlinkStreamsOlderThan(OffsetDateTime.parse(time))
        }.blockingSubscribe()
        Single.fromCallable {
            streamDAO.deleteOrphans()
        }.blockingSubscribe()
    }

    private fun clearAndFillTables() {
        db.clearAllTables()
        streamDAO.insertAll(allStreams)
        subscriptionDAO.insertAll(
            listOf(
                SubscriptionEntity.from(channelInfo("1", "https://youtube.com/channel/1", "channel-1")),
                SubscriptionEntity.from(channelInfo("2", "https://youtube.com/channel/2", "channel-2")),
                SubscriptionEntity.from(channelInfo("3", "https://youtube.com/channel/3", "channel-3")),
                SubscriptionEntity.from(channelInfo("4", "https://youtube.com/channel/4", "channel-4"))
            )
        )
        feedDAO.insertAll(
            listOf(
                FeedEntity(1, 1),
                FeedEntity(2, 1),
                FeedEntity(3, 1),
                FeedEntity(4, 2),
                FeedEntity(5, 2),
                FeedEntity(6, 3),
                FeedEntity(7, 4)
            )
        )
    }

    private fun channelInfo(id: String, url: String, name: String): ChannelInfo {
        val channelInfoConstructor = ChannelInfo::class.java.constructors
            .first { it.parameterTypes.size == 6 || it.parameterTypes.size == 5 }
        val constructorArguments: Array<Any> = if (channelInfoConstructor.parameterTypes.size == 6) {
            arrayOf<Any>(serviceId, id, url, url, name, createListLinkHandler(id, url))
        } else {
            arrayOf<Any>(serviceId, id, url, url, name)
        }
        return channelInfoConstructor.newInstance(*constructorArguments) as ChannelInfo
    }

    private fun createListLinkHandler(id: String, url: String): ListLinkHandler {
        val constructor = ListLinkHandler::class.java.constructors
            .first { it.parameterTypes.size == 5 }
        val contentFilters: List<Any> = emptyList()
        val sortFilter: Any = if (List::class.java.isAssignableFrom(constructor.parameterTypes[4])) {
            emptyList<Any>()
        } else {
            ""
        }
        return constructor.newInstance(url, url, id, contentFilters, sortFilter)
            as ListLinkHandler
    }
}
