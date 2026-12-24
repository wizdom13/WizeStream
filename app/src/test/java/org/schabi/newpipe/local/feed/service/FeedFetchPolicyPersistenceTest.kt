/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed.service

import android.app.Application
import androidx.preference.PreferenceManager
import androidx.room.Room
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Notification
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.IOException
import java.time.OffsetDateTime
import java.time.ZoneOffset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.times
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedEntity
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.feed.model.FeedLastUpdatedEntity
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.playlist.model.PlaylistEntity
import org.schabi.newpipe.database.playlist.model.PlaylistStreamEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.subscription.NotificationMode
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelTabInfo
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.search.filter.FilterItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.feed.FeedAttention
import org.schabi.newpipe.local.feed.FeedFailureReason
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.local.feed.archive.FeedArchiveSettings
import org.schabi.newpipe.local.feed.archive.withFeedArchive
import org.schabi.newpipe.local.subscription.FeedGroupIcon
import org.schabi.newpipe.local.subscription.SubscriptionViewModel
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.ServiceHelper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FeedFetchPolicyPersistenceTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val profile = ProfileManager.DEFAULT_PROFILE_ID
    private val now = OffsetDateTime.now(ZoneOffset.UTC)
    private lateinit var database: AppDatabase
    private val feed get() = database.feedDAO()
    private val subscriptions get() = database.subscriptionDAO()
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null

    @Before
    fun setUp() {
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }
        preferences.edit().clear().commit()
        ServiceHelper.setSelectedServiceId(context, 0)
        ProfileManager.getActiveProfileId(context)
        assertTrue(ProfileManager.setActiveProfile(context, profile))
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
        configure()
    }

    @After
    fun tearDown() {
        databaseField.set(null, previousDatabase)
        database.close()
        RxJavaPlugins.reset()
        RxAndroidPlugins.reset()
    }

    @Test
    fun onlyExplicitFailuresAppearAndRecoveryClearsTheDetails() {
        val target = channel("attention")
        channel("never")
        val other = channel("other", profileId = "other")
        feed.setLastUpdatedForSubscription(FeedLastUpdatedEntity(other.uid, 1, null))
        val past = now.minusHours(2).withNano(0)
        feed.setLastUpdatedForSubscription(FeedLastUpdatedEntity(target.uid, 1, past))
        val details = FeedAttention(context, profile)
        assertTrue(feed.failedUpdates(profile).blockingFirst().isEmpty())
        repeat(2) {
            persist(update(target, emptyList(), complete = false, errors = listOf(IOException("partial"))))
            assertEquals(listOf(target.uid), feed.failedUpdates(profile).blockingFirst().map { it.subscriptionId })
            assertEquals(FeedFailureReason.PARTIAL, details.read(target.uid, 1).reason)
            assertEquals(past.toInstant(), details.read(target.uid, 1).lastSuccess?.toInstant())
        }
        subscriptions.setFeedMutedForProfile(profile, listOf(target.uid), true)
        assertTrue(feed.failedUpdates(profile).blockingFirst().isEmpty())
        subscriptions.setFeedMutedForProfile(profile, listOf(target.uid), false)
        persist(update(target, emptyList()))
        assertTrue(feed.failedUpdates(profile).blockingFirst().isEmpty())
        assertNull(details.read(target.uid, 1).lastSuccess)
        assertEquals(listOf(other.uid), feed.failedUpdates("other").blockingFirst().map { it.subscriptionId })
    }

    @Test
    fun failedFastRefreshGroupsModesAndOnlyClearsTheRepairedMode() {
        val target = channel("fast")
        val failure = FeedLoadService.RequestException(target.uid, "request", IOException(), fast = true)
        FeedLoadManager(context, profile).storeResults(Flowable.just(Notification.createOnError<FeedUpdateInfo>(failure)))
            .test().assertComplete().assertNoErrors()
        fun failed() = SubscriptionViewModel.AttentionFilter(true, feed.failedUpdates(profile).blockingFirst())
        assertEquals(mapOf(target.uid to 3), failed().masks(FeedScope(FeedScope.ALL_SERVICES, 3)))
        assertEquals(mapOf(target.uid to 2), failed().masks(FeedScope(0, 2)))
        assertEquals(FeedFailureReason.FAST, FeedAttention(context, profile).read(target.uid, 2).reason)
        persist(update(target, emptyList()))
        assertTrue(failed().masks(FeedScope(0, 1)).isEmpty())
        assertEquals(mapOf(target.uid to 2), failed().masks(FeedScope(0, 2)))
        val retry = ChannelFeedRefreshRequest.from(target).copy(retryMask = 2)
        assertTrue(retry.matches(target))
        target.feedMuted = true
        assertFalse(retry.matches(target))
        target.feedMuted = false
        target.youtubeModeMask = 1
        subscriptions.update(target)
        assertFalse(retry.matches(target))
        assertTrue(feed.failedUpdates(profile).blockingFirst().isEmpty())
    }

    @Test
    fun completeReplacementRemovesOnlyOwnedMembershipAndProtectsReferencesAndArchive() {
        val target = channel("target")
        val other = channel("other")
        val foreign = channel("foreign", profileId = "another-profile")
        val otherService = channel("other service", service = 3)
        val history = cache(target, "history")
        val liked = cache(target, "liked")
        val playlist = cache(target, "playlist")
        val orphan = cache(target, "orphan")
        val shared = cache(target, "shared")
        feed.insert(FeedEntity(shared.uid, other.uid))
        val music = cache(target, "music mode", mode = 2)
        val mixed = cache(target, "legacy mixed mode", mode = 3)
        val outside = listOf(cache(other, "other old", now.minusYears(1)), cache(foreign, "foreign old", now.minusYears(1)), cache(otherService, "service old", now.minusYears(1)))
        database.streamHistoryDAO().insert(StreamHistoryEntity(history.uid, now, 3, profile))
        val playlistIds = listOf("Likes" to liked, "Saved" to playlist).mapIndexed { index, (name, stream) ->
            database.playlistDAO().insert(PlaylistEntity(name = name, isThumbnailPermanent = false, thumbnailStreamId = -1, displayIndex = index.toLong())).also {
                database.playlistStreamDAO().insert(PlaylistStreamEntity(it, stream.uid, 0))
            }
        }
        val groups = listOf("one", "two").map { name ->
            database.feedGroupDAO().insert(FeedGroupEntity(0, name, FeedGroupIcon.ALL)).also {
                database.feedGroupDAO().updateSubscriptionsForGroupForProfile(profile, it, listOf(target.uid))
            }
        }
        FeedArchiveSettings.set(context, profile, 1)
        withFeedArchive(context) { it.record(profile, listOf(history.toStreamInfoItem())) }
        val fresh = item(target, "new")
        val info = update(target, listOf(fresh))

        persist(info)

        assertEquals(setOf("new", "music mode", "legacy mixed mode"), titles(target))
        assertEquals(setOf(shared.uid, outside[0].uid), feed.getMemberships(other.uid).map { it.streamId }.toSet())
        listOf(history, liked, playlist, shared, music, mixed).plus(outside).forEach { assertNotNull(database.streamDAO().getStreamDirect(it.uid)) }
        assertNull(database.streamDAO().getStreamDirect(orphan.uid))
        assertEquals(listOf(history.uid), database.streamHistoryDAO().getAllDirectForProfile(profile).map { it.streamUid })
        assertEquals(listOf(liked.uid, playlist.uid), playlistIds.flatMap { database.playlistStreamDAO().getQuickAddEntries(it) }.map { it.streamUid })
        assertEquals(groups, database.feedGroupDAO().getGroupIdsForSubscriptionDirectForProfile(profile, target.uid))
        groups.forEach { assertEquals(listOf(target.uid), database.feedGroupDAO().getSubscriptionIdsForDirect(it)) }
        assertEquals(setOf(history.url, fresh.url), withFeedArchive(context) { it.page(profile, 0).map { row -> row.url }.toSet() })
        assertNull(info.fetchContext)
        database.query("PRAGMA foreign_key_check", null).use { assertFalse(it.moveToFirst()) }
    }

    @Test
    fun replacementKeepsUnrequestedKnownCategoriesLiveUpcomingAndUnknownDates() {
        val target = channel("target")
        val retained = listOf(
            cache(target, "course", category = "COURSES"),
            cache(target, "podcast", category = "PODCASTS"),
            cache(target, "future category", category = "NEW_CATEGORY"),
            cache(target, "short", short = true),
            cache(target, "live", type = StreamType.LIVE_STREAM),
            cache(target, "scheduled", upcoming = true),
            cache(target, "unknown", date = null),
            cache(target, "synthetic", synthetic = true)
        )
        cache(target, "dated video")
        persist(update(target, listOf(item(target, "fresh"))))
        assertEquals(retained.map { it.title }.toSet() + "fresh", titles(target))
    }

    @Test
    fun keepOlderMergesWithinNormalRetentionAndDoesNotAgeOtherScopes() {
        configure(keepOlder = true)
        val target = channel("target")
        val other = channel("other")
        cache(target, "recent cached")
        cache(target, "expired", now.minusYears(1))
        cache(other, "other expired", now.minusYears(1))
        persist(update(target, listOf(item(target, "fresh"))))
        assertEquals(setOf("recent cached", "fresh"), titles(target))
        assertEquals(setOf("other expired"), titles(other))
    }

    @Test
    fun partialOrFailedExtractionCannotPruneEvenVeryOldCachedEntries() {
        listOf(false to emptyList(), true to listOf(IOException("partial tab"))).forEachIndexed { index, (complete, errors) ->
            val target = channel("target $index")
            cache(target, "old $index", now.minusYears(1))
            cache(target, "live $index", type = StreamType.LIVE_STREAM)
            persist(update(target, listOf(item(target, "fresh $index")), complete = complete, errors = errors))
            assertEquals(setOf("old $index", "live $index", "fresh $index"), titles(target))
        }
    }

    @Test
    fun changedMembershipTimestampOrNewerRequestPreventsStaleReplacement() {
        repeat(3) { kind ->
            val target = channel("target $kind")
            cache(target, "cached $kind")
            val info = update(target, listOf(item(target, "fresh $kind")))
            when (kind) {
                0 -> cache(target, "concurrent")
                1 -> feed.setLastUpdatedForSubscription(FeedLastUpdatedEntity(target.uid, 1, now))
                else -> FeedRefreshTicket.begin(profile, target.uid)
            }
            persist(info)
            assertTrue("Stale case $kind", "cached $kind" in titles(target))
            assertTrue("fresh $kind" in titles(target))
            if (kind == 0) assertTrue("concurrent" in titles(target))
        }
    }

    @Test
    fun changedSelectionOrReusedSubscriptionIdentityCannotDeleteTheOldCache() {
        val target = channel("target")
        cache(target, "cached")
        val staleSettings = update(target, listOf(item(target, "fresh")))
        preferences.edit().putStringSet(context.getString(R.string.feed_fetch_channel_tabs_key), setOf(context.getString(R.string.fetch_channel_tabs_shorts))).commit()
        persist(staleSettings)
        assertEquals(setOf("cached", "fresh"), titles(target))
        configure()
        val staleIdentity = update(target, listOf(item(target, "wrong identity")))
        target.url = "https://example.com/replaced-channel"
        subscriptions.update(target)
        val result = persist(staleIdentity)
        assertTrue(result.single().isOnComplete)
        assertEquals(setOf("cached", "fresh"), titles(target))
        assertNull(database.streamDAO().getStreamDirect(0, staleIdentity.streams.single().url))
    }

    @Test
    fun cancellationAfterPlanningRollsBackNewRowsMembershipAndNotifications() {
        val target = channel("target")
        cache(target, "cached")
        val before = feed.getMemberships(target.uid)
        val info = update(target, listOf(item(target, "fresh")))
        var published = 0
        lateinit var manager: FeedLoadManager
        manager = FeedLoadManager(context, profile) { _, _, _ ->
            val publish: () -> Unit = { published++ }
            manager.cancel()
            publish
        }
        val result = persist(info, manager)
        assertTrue(result.single().isOnComplete)
        assertEquals(before, feed.getMemberships(target.uid))
        assertEquals(target, subscriptions.getSubscriptionForProfile(profile, target.uid))
        assertNull(database.streamDAO().getStreamDirect(0, info.streams.single().url))
        assertEquals(0, published)
        assertTrue(feed.getRefreshUpdates(profile, target.uid, 1).isEmpty())
    }

    @Test
    fun removedYoutubeModeCannotBeRestoredByAnOlderRefresh() {
        val target = channel("target")
        cache(target, "cached music", mode = 2)
        val info = update(target, listOf(item(target, "stale regular")))
        target.youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_MUSIC
        subscriptions.update(target)
        assertTrue(persist(info).single().isOnComplete)
        assertEquals(setOf("cached music"), titles(target))
        assertTrue(feed.getRefreshUpdates(profile, target.uid, 1).isEmpty())
        assertEquals(SubscriptionEntity.YOUTUBE_MODE_MUSIC, subscriptions.getSubscriptionForProfile(profile, target.uid)!!.youtubeModeMask)
    }

    @Test
    fun profileSwitchDuringTheWriteRollsBackRatherThanPublishingStaleResults() {
        val target = channel("target")
        cache(target, "cached")
        val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
        assertTrue(ProfileManager.setActiveProfile(context, profile))
        val info = update(target, listOf(item(target, "fresh")))
        val manager = FeedLoadManager(context, profile) { _, _, _ ->
            assertTrue(ProfileManager.setActiveProfile(context, other.id))
            null
        }
        assertTrue(persist(info, manager).single().isOnComplete)
        assertEquals(setOf("cached"), titles(target))
        assertEquals(target, subscriptions.getSubscriptionForProfile(profile, target.uid))
        assertNull(database.streamDAO().getStreamDirect(0, info.streams.single().url))
        assertEquals(other.id, ProfileManager.getActiveProfileId(context))
    }

    @Test
    fun removedProfileCannotPersistAnAlreadyExtractedResult() {
        val removed = requireNotNull(ProfileManager.createProfile(context, "Removed"))
        assertTrue(ProfileManager.setActiveProfile(context, removed.id))
        val target = channel("removed target", profileId = removed.id)
        cache(target, "cached")
        val info = update(target, listOf(item(target, "fresh")))
        val manager = FeedLoadManager(context, removed.id)
        assertTrue(ProfileManager.deleteProfile(context, removed.id))
        assertTrue(persist(info, manager).single().isOnComplete)
        assertEquals(setOf("cached"), titles(target))
        assertNull(database.streamDAO().getStreamDirect(0, info.streams.single().url))
    }

    @Test
    fun changingOptionsAfterPlanningRollsBackDestructiveWork() {
        val target = channel("target")
        cache(target, "cached")
        val info = update(target, listOf(item(target, "fresh")))
        val manager = FeedLoadManager(context, profile) { _, _, _ ->
            configure(keepOlder = true)
            null
        }
        assertTrue(persist(info, manager).single().isOnComplete)
        assertEquals(setOf("cached"), titles(target))
        assertNull(database.streamDAO().getStreamDirect(0, info.streams.single().url))
    }

    @Test
    fun databaseFailureAfterReplacementRollsBackTheEntireRefresh() {
        val target = channel("target")
        cache(target, "cached")
        val info = update(target, listOf(item(target, "fresh")))
        val before = feed.getMemberships(target.uid)
        var published = false
        val manager = FeedLoadManager(context, profile) { _, _, _ -> { published = true } }
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_feed_metadata BEFORE UPDATE ON subscriptions BEGIN SELECT RAISE(ABORT, 'fixture metadata failure'); END"
        )
        manager.storeResults(Flowable.just(Notification.createOnNext(info))).test().assertError { error ->
            generateSequence(error) { it.cause }.any { it.message?.contains("fixture metadata failure") == true }
        }
        assertEquals(before, feed.getMemberships(target.uid))
        assertEquals(target, subscriptions.getSubscriptionForProfile(profile, target.uid))
        assertNull(database.streamDAO().getStreamDirect(0, info.streams.single().url))
        assertTrue(feed.getRefreshUpdates(profile, target.uid, 1).isEmpty())
        assertFalse(published)
    }

    @Test
    fun attentionRetryUsesFullChannelWithoutDisablingFastRefreshOrRepairingOtherModes() {
        val fastKey = context.getString(R.string.feed_use_dedicated_fetch_method_key)
        preferences.edit().remove(FeedFetchOptions.MODE_KEY).putBoolean(fastKey, true).commit()
        val target = channel("retry")
        val url = requireNotNull(target.url)
        for (mode in 1..2) feed.setLastUpdatedForSubscription(FeedLastUpdatedEntity(target.uid, mode, null))
        val metadata = ChannelInfo(0, "fixture", url, url, "Refreshed", ListLinkHandler(url, url, "fixture", emptyList(), emptyList()))
        mockStatic(ExtractorHelper::class.java).use { extractor ->
            extractor.`when`<Single<ChannelInfo>> { ExtractorHelper.getChannelInfo(0, url, true) }.thenReturn(Single.just(metadata))
            val request = ChannelFeedRefreshRequest.from(target).copy(retryMask = 1)
            FeedLoadManager(context, profile).startLoadingSubscription(request)
                .test().assertComplete().assertNoErrors().assertValue { it.single().isOnNext }
            extractor.verify({ ExtractorHelper.getChannelInfo(0, url, true) }, times(1))
        }
        assertEquals(listOf(2), feed.failedUpdates(profile).blockingFirst().map { it.youtubeModeMask })
        assertTrue(preferences.getBoolean(fastKey, false))
    }

    @Test
    fun customPolicyUsesFullSelectedTabsEvenWhenFastRssIsEnabled() {
        preferences.edit()
            .putBoolean(context.getString(R.string.feed_use_dedicated_fetch_method_key), true)
            .putStringSet(context.getString(R.string.show_channel_tabs_key), setOf(context.getString(R.string.show_channel_tabs_shorts)))
            .commit()
        val target = channel("target")
        cache(target, "old")
        val videos = tab(ChannelTabs.VIDEOS)
        val shorts = tab(ChannelTabs.SHORTS)
        val url = requireNotNull(target.url)
        val metadata = ChannelInfo(0, "fixture", url, url, "Refreshed", ListLinkHandler(url, url, "fixture", emptyList(), emptyList())).apply {
            tabs = listOf(videos, shorts)
        }
        val fresh = item(target, "fresh", now)
        mockStatic(ExtractorHelper::class.java).use { extractor ->
            extractor.`when`<Single<ChannelInfo>> { ExtractorHelper.getChannelInfo(0, url, true) }.thenReturn(Single.just(metadata))
            extractor.`when`<Single<ChannelTabInfo>> { ExtractorHelper.getChannelTab(0, videos, true) }.thenReturn(
                Single.just(ChannelTabInfo(0, videos).apply { relatedItems = listOf(fresh) })
            )
            FeedLoadManager(context, profile).startLoadingSubscription(ChannelFeedRefreshRequest.from(target))
                .test().assertComplete().assertNoErrors().assertValue { it.single().isOnNext }
            extractor.verify({ ExtractorHelper.getChannelInfo(0, url, true) }, times(1))
            extractor.verify({ ExtractorHelper.getChannelTab(0, videos, true) }, times(1))
            extractor.verifyNoMoreInteractions()
        }
        assertEquals(setOf("fresh"), titles(target))
        assertTrue(preferences.getBoolean(context.getString(R.string.feed_use_dedicated_fetch_method_key), false))
        assertEquals(setOf(context.getString(R.string.show_channel_tabs_shorts)), preferences.getStringSet(context.getString(R.string.show_channel_tabs_key), null))
    }

    @Test
    fun defaultsAndUnknownStoredModeLeaveExistingFetchBehaviorEnabled() {
        preferences.edit().remove(FeedFetchOptions.MODE_KEY).remove(FeedFetchOptions.KEEP_OLDER_KEY).commit()
        assertFalse(FeedFetchOptions.read(context).custom)
        assertTrue(FeedFetchOptions.read(context).keepOlder)
        preferences.edit().putString(FeedFetchOptions.MODE_KEY, "future value").commit()
        assertFalse(FeedFetchOptions.read(context).custom)
    }

    private fun configure(keepOlder: Boolean = false) {
        preferences.edit().putString(FeedFetchOptions.MODE_KEY, FeedFetchMode.TODAY.key)
            .putBoolean(FeedFetchOptions.KEEP_OLDER_KEY, keepOlder)
            .putStringSet(context.getString(R.string.feed_fetch_channel_tabs_key), setOf(context.getString(R.string.fetch_channel_tabs_videos)))
            .commit()
    }

    private fun channel(name: String, profileId: String = profile, service: Int = 0) = SubscriptionEntity(
        serviceId = service,
        url = "https://example.com/channel/$name",
        name = name,
        profileId = profileId,
        youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_ALL
    ).apply { uid = subscriptions.insert(this) }

    private fun item(target: SubscriptionEntity, name: String, date: OffsetDateTime = now.minusMinutes(1)) = StreamInfoItem(target.serviceId, "https://example.com/${target.uid}/$name", name, StreamType.VIDEO_STREAM).apply {
        uploaderName = target.name
        uploaderUrl = target.url
        uploadDate = DateWrapper(date)
    }

    private fun cache(
        target: SubscriptionEntity,
        name: String,
        date: OffsetDateTime? = now.minusDays(2),
        type: StreamType = StreamType.VIDEO_STREAM,
        mode: Int = 1,
        category: String? = null,
        short: Boolean = false,
        upcoming: Boolean? = null,
        synthetic: Boolean = false
    ) = StreamEntity(
        serviceId = target.serviceId, url = "https://example.com/${target.uid}/$name", title = name, streamType = type,
        duration = 60, uploader = target.name.orEmpty(), uploaderUrl = target.url, uploadDate = date,
        contentCategory = category, isShortFormContent = short, upcomingStatus = upcoming,
        isUploadDateApproximation = synthetic
    ).apply {
        uid = database.streamDAO().insert(this)
        feed.insert(FeedEntity(uid, target.uid, mode, 1234))
    }

    private fun update(target: SubscriptionEntity, items: List<StreamInfoItem>, complete: Boolean = true, errors: List<Throwable> = emptyList()): FeedUpdateInfo {
        val options = FeedFetchOptions.read(context)
        return FeedUpdateInfo(
            uid = target.uid, notificationMode = NotificationMode.DISABLED, notificationKeywords = "", name = "Refreshed ${target.name}",
            avatarUrl = null, url = requireNotNull(target.url), serviceId = target.serviceId, youtubeModeMask = 1,
            description = null, subscriberCount = null, streams = items, errors = errors
        ).apply {
            fetchContext = FeedRefreshContext(
                options, options.policy(now, ZoneOffset.UTC), complete, options.tabs,
                FeedCacheSnapshot.capture(database, target.profileId, target.uid, 1), FeedRefreshTicket.begin(target.profileId, target.uid), target.serviceId, target.url, 1
            )
        }
    }

    private fun persist(info: FeedUpdateInfo, manager: FeedLoadManager = FeedLoadManager(context, profile)): List<Notification<FeedUpdateInfo>> = manager.storeResults(Flowable.just(Notification.createOnNext(info)))
        .test().assertComplete().assertNoErrors().values().single()

    private fun titles(target: SubscriptionEntity) = feed.getMemberships(target.uid).mapNotNull { database.streamDAO().getStreamDirect(it.streamId)?.title }.toSet()

    private fun tab(name: String) = ListLinkHandler(name, name, name, listOf(FilterItem(0, name)), emptyList())
}
