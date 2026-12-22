/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.download

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import androidx.preference.PreferenceManager
import androidx.room.Room
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import com.google.common.util.concurrent.Futures
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.IOException
import java.time.OffsetDateTime
import java.util.UUID
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.MockedStatic
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelTabInfo
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.search.filter.FilterItem
import org.schabi.newpipe.extractor.services.rss.RssEnclosure
import org.schabi.newpipe.extractor.services.rss.RssEpisode
import org.schabi.newpipe.extractor.services.rss.RssEpisodeStorage
import org.schabi.newpipe.extractor.services.rss.RssFeed
import org.schabi.newpipe.extractor.services.rss.RssFeedMetadata
import org.schabi.newpipe.extractor.services.youtube.YoutubeService
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.subscription.PodcastEpisodeStorage
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.settings.NewPipeSettings
import org.schabi.newpipe.streams.io.StoredDirectoryHelper
import org.schabi.newpipe.util.DeviceUtils
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.ServiceHelper
import us.shandian.giga.service.DownloadManager
import us.shandian.giga.service.DownloadManagerService

/** Real worker, profile preferences, feed queries, persistence, and download receipts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AutomaticDownloadWorkerTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val defaultProfile = ProfileManager.DEFAULT_PROFILE_ID
    private val now = OffsetDateTime.now()
    private lateinit var database: AppDatabase
    private val subscriptions get() = database.subscriptionDAO()
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val rules get() = context.getSharedPreferences("automatic-channel-downloads", Context.MODE_PRIVATE)
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private val pluginProfileField = PluginManager::class.java.getDeclaredField("loadedProfileId").apply { isAccessible = true }
    private var previousDatabase: Any? = null
    private var previousPluginProfile: Any? = null
    private lateinit var extractor: MockedStatic<ExtractorHelper>
    private lateinit var factory: MockedStatic<BulkDownloadMissionFactory>
    private lateinit var deviceUtils: MockedStatic<DeviceUtils>
    private lateinit var serviceContext: DownloadContext
    private val fixtures = mutableMapOf<Pair<Int, String>, ChannelFixture>()
    private val missions = mutableListOf<Mission>()
    private val loadedChannels = mutableListOf<Long>()
    private val loadedStreams = mutableListOf<String>()
    private var beforeChannel: (SubscriptionEntity) -> Unit = {}
    private var beforeStream: (SubscriptionEntity) -> Unit = {}
    private var foregroundCount = 0

    @Before
    fun setUp() {
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }
        preferences.edit().clear().putBoolean(AutomaticDownloads.ENABLED, true).commit()
        rules.edit().clear().commit()
        context.deleteDatabase("automatic-downloads.db")
        ServiceHelper.setSelectedServiceId(context, ServiceList.YouTube.serviceId)
        ProfileManager.getActiveProfileId(context)
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
        previousPluginProfile = pluginProfileField.get(null)
        pluginProfileField.set(null, defaultProfile)

        // This plain Application fixture has no App singleton for the Fire TV device probe.
        deviceUtils = mockStatic(DeviceUtils::class.java) { invocation ->
            if (invocation.method.name == "isFireTv") false else invocation.callRealMethod()
        }
        val directStorage = !NewPipeSettings.useStorageAccessFramework(context)
        val directory = mock(StoredDirectoryHelper::class.java).apply {
            `when`(isDirect).thenReturn(directStorage)
            `when`(canWrite()).thenReturn(true)
        }
        val manager = mock(DownloadManager::class.java)
        val binder = mock(DownloadManagerService.DownloadManagerBinder::class.java).apply {
            `when`(mainStorageAudio).thenReturn(directory)
            `when`(mainStorageVideo).thenReturn(directory)
            `when`(downloadManager).thenReturn(manager)
        }
        serviceContext = DownloadContext(context, binder)
        extractor = mockStatic(ExtractorHelper::class.java) { invocation ->
            val serviceId = invocation.arguments[0] as Int
            when (invocation.method.name) {
                "getChannelInfo" -> {
                    val fixture = fixtures.getValue(serviceId to (invocation.arguments[1] as String))
                    Single.fromCallable {
                        loadedChannels += fixture.channel.uid
                        beforeChannel(fixture.channel)
                        fixture.info()
                    }
                }

                "getChannelTab" -> {
                    val tab = invocation.arguments[1] as ListLinkHandler
                    val fixture = fixtures.values.single { it.channel.serviceId == serviceId && it.tab == tab }
                    Single.just(ChannelTabInfo(serviceId, tab).apply { relatedItems = fixture.streams })
                }

                "getStreamInfo" -> {
                    val url = invocation.arguments[1] as String
                    val fixture = fixtures.values.single { item ->
                        item.channel.serviceId == serviceId && item.streams.any { it.url == url }
                    }
                    Single.fromCallable {
                        loadedStreams += url
                        beforeStream(fixture.channel)
                        StreamInfo(serviceId, url, url, "Upload").apply { streamType = StreamType.VIDEO_STREAM }
                    }
                }

                else -> throw AssertionError("Unexpected extraction: ${invocation.method.name}")
            }
        }
        factory = mockStatic(BulkDownloadMissionFactory::class.java) { invocation ->
            assertEquals("enqueue", invocation.method.name)
            missions += Mission(
                (invocation.arguments[2] as StreamInfo).url,
                (invocation.arguments[6] as AutomaticMission).profileId,
                invocation.arguments[3] as BulkDownloadMissionFactory.MediaType
            )
            null
        }
    }

    @After
    fun tearDown() {
        if (::factory.isInitialized) factory.close()
        if (::extractor.isInitialized) extractor.close()
        if (::deviceUtils.isInitialized) deviceUtils.close()
        pluginProfileField.set(null, previousPluginProfile)
        databaseField.set(null, previousDatabase)
        if (::database.isInitialized) database.close()
        RxJavaPlugins.reset()
        RxAndroidPlugins.reset()
    }

    @Test
    fun inactiveProfileRuleRefreshesAndDownloadsForItsOwner() {
        val owner = profile("Downloads")
        val unrelated = channel(defaultProfile, "same-channel")
        val target = channel(owner, "same-channel")
        enable(target, audio = true)
        activate(defaultProfile)

        runWorker()

        assertEquals(listOf(target.uid), loadedChannels)
        assertEquals(listOf(Mission(streams(target).single().url, owner, BulkDownloadMissionFactory.MediaType.AUDIO)), missions)
        assertEquals(1, database.feedDAO().getMemberships(target.uid).size)
        assertTrue(database.feedDAO().getMemberships(unrelated.uid).isEmpty())
        assertEquals(defaultProfile, ProfileManager.getActiveProfileId(context))
        assertEquals(1, foregroundCount)
        assertEquals(1, serviceContext.bindings)
        assertEquals(1, serviceContext.unbindings)
    }

    @Test
    fun profileSwitchesDuringFeedAndStreamExtractionDoNotRedirectOwnership() {
        val owner = profile("Downloads")
        val other = profile("Other")
        val foreign = channel(other, "same-channel")
        val target = channel(owner, "same-channel")
        enable(target)
        activate(defaultProfile)
        beforeChannel = { activate(other) }
        beforeStream = { activate(defaultProfile) }

        runWorker()

        assertEquals(listOf(owner), missions.map { it.profileId })
        assertEquals(1, database.feedDAO().getMemberships(target.uid).size)
        assertTrue(database.feedDAO().getMemberships(foreign.uid).isEmpty())
        assertEquals(defaultProfile, ProfileManager.getActiveProfileId(context))
    }

    @Test
    fun deletingAnOwnerDuringFeedExtractionDoesNotRestoreItsFeedOrQueueDownloads() {
        val owner = profile("Temporary")
        val target = channel(owner, "temporary")
        enable(target)
        activate(defaultProfile)
        beforeChannel = { deleteProfile(owner) }

        runWorker()

        assertNull(ProfileManager.getProfile(context, owner))
        assertTrue(database.feedDAO().getMemberships(target.uid).isEmpty())
        assertTrue(loadedStreams.isEmpty())
        assertTrue(missions.isEmpty())
    }

    @Test
    fun deletingAnOwnerDuringStreamExtractionDoesNotEnqueueTheLateResult() {
        val owner = profile("Temporary")
        val target = channel(owner, "temporary")
        enable(target)
        activate(defaultProfile)
        beforeStream = { deleteProfile(owner) }

        runWorker()

        assertEquals(1, loadedStreams.size)
        assertTrue(missions.isEmpty())
        AutomaticDownloadHistory(context).use { history ->
            assertFalse(history.contains(target.uid, streams(target).single().url))
        }
    }

    @Test
    fun subscriptionAndRuleChangesDuringExtractionPreventEnqueue() {
        val owner = profile("Downloads")
        activate(defaultProfile)
        val changes: List<(SubscriptionEntity) -> Unit> = listOf(
            { subscriptions.deleteAllForProfile(it.profileId) },
            { subscriptions.setFeedMutedForProfile(it.profileId, listOf(it.uid), true) },
            { rules.edit().remove(it.uid.toString()).commit() },
            { enable(it, audio = true) },
            { rules.edit().putInt(it.uid.toString(), 7).commit() },
            { preferences.edit().putBoolean(AutomaticDownloads.ENABLED, false).commit() }
        )
        changes.forEachIndexed { index, change ->
            rules.edit().clear().commit()
            preferences.edit().putBoolean(AutomaticDownloads.ENABLED, true).commit()
            val target = channel(owner, "changed-$index")
            enable(target)
            beforeStream = change
            runWorker()
            assertEquals(index + 1, loadedStreams.size)
            assertTrue("Change $index queued a stale download", missions.isEmpty())
        }
    }

    @Test
    fun allProfilesShareTheTwentyDownloadBudgetAndThreePerChannelLimit() {
        val other = profile("Other")
        activate(defaultProfile)
        val targets = listOf(defaultProfile, other).flatMap { owner ->
            (1..4).map { index -> channel(owner, "$owner-$index", count = 5).also(::enable) }
        }

        runWorker()

        assertEquals(20, missions.size)
        assertEquals(targets.map { it.uid }.toSet(), loadedChannels.toSet())
        assertEquals(setOf(defaultProfile, other), missions.map { it.profileId }.toSet())
        for (target in targets) {
            val urls = streams(target).map { it.url }.toSet()
            val queued = missions.filter { it.url in urls }
            assertTrue(queued.size <= 3)
            assertTrue(queued.all { it.profileId == target.profileId })
        }
        assertEquals(1, serviceContext.bindings)
        assertEquals(1, serviceContext.unbindings)
    }

    @Test
    fun cancellationDuringOneProfileStopsItsFeedAndSubsequentProfiles() {
        val other = profile("Other")
        val targets = listOf(channel(defaultProfile, "first"), channel(other, "second"))
        targets.forEach(::enable)
        activate(defaultProfile)
        val worker = worker()
        beforeChannel = { worker.onStopped() }

        runWorker(worker)

        assertEquals(1, loadedChannels.size)
        assertTrue(targets.all { database.feedDAO().getMemberships(it.uid).isEmpty() })
        assertTrue(missions.isEmpty())
        assertEquals(0, serviceContext.bindings)
    }

    @Test
    fun unavailableServicesAndAnotherProfilesPluginCredentialsAreSkipped() {
        val owner = profile("Downloads")
        activate(defaultProfile)
        val plugin = FixtureService(73421)
        assertNull(ServiceList.getById(plugin.serviceId))
        ServiceList.register(plugin)
        try {
            val builtin = channel(owner, "builtin")
            val pluginTarget = channel(owner, "plugin", serviceId = plugin.serviceId)
            val unavailable = channel(owner, "unavailable", serviceId = 84532)
            listOf(builtin, pluginTarget, unavailable).forEach(::enable)

            runWorker()

            assertEquals(listOf(builtin.uid), loadedChannels)
            assertEquals(listOf(streams(builtin).single().url), missions.map { it.url })
            assertTrue(database.feedDAO().getMemberships(pluginTarget.uid).isEmpty())

            pluginProfileField.set(null, owner)
            runWorker()

            assertEquals(setOf(builtin.uid, pluginTarget.uid), loadedChannels.toSet())
            assertEquals(setOf(streams(builtin).single().url, streams(pluginTarget).single().url), missions.map { it.url }.toSet())
            assertTrue(missions.all { it.profileId == owner })
            assertTrue(database.feedDAO().getMemberships(unavailable.uid).isEmpty())
        } finally {
            ServiceList.unregister(plugin.serviceId)
        }
    }

    @Test
    fun oneProfilesFeedFailureStillQueuesAnotherProfilesDownloadsAndRetries() {
        val owner = profile("Downloads")
        val broken = channel(defaultProfile, "broken")
        val target = channel(owner, "working")
        listOf(broken, target).forEach(::enable)
        activate(defaultProfile)
        beforeChannel = { if (it.uid == broken.uid) throw IOException("Channel unavailable") }

        runWorker(expected = Result.retry())

        assertEquals(setOf(broken.uid, target.uid), loadedChannels.toSet())
        assertEquals(listOf(owner), missions.map { it.profileId })
        assertEquals(1, serviceContext.unbindings)
    }

    @Test
    fun podcastStreamExtractionSavesEnclosureFallbacksOnlyForTheRuleOwner() {
        val owner = profile("Podcasts")
        val target = channel(owner, "show", serviceId = ServiceList.Podcasts.serviceId)
        enable(target, audio = true)
        activate(defaultProfile)
        PodcastEpisodeStorage.initialize(context)
        PodcastEpisodeStorage.files(context).stageRestore {}.use {
            it.apply()
            it.commit()
        }
        val podcast = RssFeed(
            RssFeedMetadata("https://example.org/show.xml", "Show", "", null, null, null),
            listOf(RssEpisode("guid", "Episode", "", null, null, null, null, -1, listOf(RssEnclosure("https://example.org/audio.mp3", "audio/mpeg"))))
        )
        beforeStream = { RssEpisodeStorage.capture().save(podcast) }

        runWorker()

        assertEquals(listOf(owner), missions.map { it.profileId })
        assertNull(RssEpisodeStorage.capture().load(podcast.metadata.url, "guid"))
        PodcastEpisodeStorage.withProfile(owner) {
            assertEquals("guid", RssEpisodeStorage.capture().load(podcast.metadata.url, "guid")?.episode?.id)
        }
    }

    private fun profile(name: String) = requireNotNull(ProfileManager.createProfile(context, name)).id

    private fun activate(profileId: String) = assertTrue(ProfileManager.setActiveProfile(context, profileId))

    private fun deleteProfile(profileId: String) {
        subscriptions.deleteAllForProfile(profileId)
        assertTrue(ProfileManager.deleteProfile(context, profileId))
    }

    private fun channel(
        profileId: String,
        slug: String,
        count: Int = 1,
        serviceId: Int = ServiceList.YouTube.serviceId
    ): SubscriptionEntity {
        val url = "https://$serviceId.example.org/channel/$slug"
        val channel = SubscriptionEntity(serviceId = serviceId, url = url, name = slug, profileId = profileId)
            .apply { uid = subscriptions.insert(this) }
        val tab = ListLinkHandler("$url/videos", "$url/videos", slug, listOf(FilterItem(0, ChannelTabs.VIDEOS)), emptyList())
        val streams = (1..count).map { index ->
            StreamInfoItem(serviceId, "$url/upload/$index", "Upload $index", StreamType.VIDEO_STREAM).apply {
                uploaderName = slug
                uploaderUrl = url
                uploadDate = DateWrapper(now)
                duration = 60
            }
        }
        fixtures[serviceId to url] = ChannelFixture(channel, tab, streams)
        return channel
    }

    private fun streams(channel: SubscriptionEntity) = fixtures.getValue(channel.serviceId to requireNotNull(channel.url)).streams

    private fun enable(channel: SubscriptionEntity, audio: Boolean = false) {
        rules.edit().putString(
            channel.uid.toString(),
            JSONObject().put("service", channel.serviceId).put("url", channel.url)
                .put("name", channel.name).put("audio", audio)
                .put("since", now.minusHours(1).toInstant().toEpochMilli()).toString()
        ).commit()
    }

    private fun worker(): AutomaticDownloadWorker {
        val parameters = mock(WorkerParameters::class.java).apply {
            `when`(id).thenReturn(UUID.randomUUID())
            `when`(foregroundUpdater).thenReturn(
                ForegroundUpdater { _, _, _ ->
                    foregroundCount++
                    Futures.immediateVoidFuture()
                }
            )
        }
        return AutomaticDownloadWorker(serviceContext, parameters)
    }

    private fun runWorker(worker: AutomaticDownloadWorker = worker(), expected: Result = Result.success()) {
        worker.createWork().test().assertComplete().assertNoErrors().assertValue(expected)
    }

    private data class Mission(val url: String, val profileId: String, val type: BulkDownloadMissionFactory.MediaType)

    private data class ChannelFixture(val channel: SubscriptionEntity, val tab: ListLinkHandler, val streams: List<StreamInfoItem>) {
        fun info(): ChannelInfo {
            val url = requireNotNull(channel.url)
            return ChannelInfo(channel.serviceId, url, url, url, requireNotNull(channel.name), ListLinkHandler(url, url, url, emptyList(), emptyList())).apply {
                tabs = listOf(tab)
                description = "Fixture channel"
            }
        }
    }

    private class DownloadContext(context: Context, private val binder: DownloadManagerService.DownloadManagerBinder) : ContextWrapper(context) {
        var bindings = 0
        var unbindings = 0

        override fun getApplicationContext(): Context = this

        override fun bindService(service: Intent, connection: ServiceConnection, flags: Int): Boolean {
            bindings++
            connection.onServiceConnected(ComponentName(this, DownloadManagerService::class.java), binder)
            return true
        }

        override fun unbindService(connection: ServiceConnection) {
            unbindings++
        }
    }

    private class FixtureService(id: Int) : YoutubeService(id) {
        override fun getServiceInfo(): StreamingService.ServiceInfo = StreamingService.ServiceInfo("Fixture plugin", emptyList())
        override fun getBaseUrl(): String = "https://$serviceId.example.org"
    }
}
