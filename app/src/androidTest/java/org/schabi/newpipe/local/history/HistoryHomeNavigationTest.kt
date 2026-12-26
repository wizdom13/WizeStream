/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.View
import android.view.ViewTreeObserver
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player as Media3Player
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.viewpager.widget.ViewPager
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.tabs.TabLayout
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.stream.StreamStatisticsEntry
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.downloader.StreamingResponse
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.rss.RssEpisodeSnapshot
import org.schabi.newpipe.extractor.services.rss.RssEpisodeStorage
import org.schabi.newpipe.extractor.services.rss.RssEpisodeStore
import org.schabi.newpipe.extractor.services.rss.RssFeed
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.fragments.MainFragment
import org.schabi.newpipe.local.LocalItemListAdapter
import org.schabi.newpipe.local.feed.FeedFragment
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.local.feed.service.FeedEventManager
import org.schabi.newpipe.local.feed.service.FeedLoadService
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.settings.tabs.Tab
import org.schabi.newpipe.settings.tabs.TabsManager
import org.schabi.newpipe.util.KEY_MAIN_PAGE_CHANGE
import org.schabi.newpipe.util.KEY_THEME_CHANGE
import org.schabi.newpipe.util.NavigationHelper

/** Exercises the production Home pager with native SQLite and a real, network-independent player. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class HistoryHomeNavigationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private val databaseName = "history-navigation-${UUID.randomUUID()}.db"
    private val video by lazy { File(context.cacheDir, "history-navigation-${UUID.randomUUID()}.mp4") }
    private val streamCount = (InstrumentationRegistry.getArguments().getString("historyNavigationStreams") ?: "5000").toInt()
    private lateinit var database: AppDatabase
    private lateinit var profile: String
    private lateinit var savedPreferences: Map<String, Any?>
    private var previousDatabase: Any? = null
    private var databaseInstalled = false

    @Before
    fun isolateHistoryAndNavigation() {
        require(streamCount in 101..100_000) { "historyNavigationStreams must be between 101 and 100000" }
        val keys = listOf(
            R.string.saved_tabs_key,
            R.string.main_tabs_position_key,
            R.string.tablet_mode_key,
            R.string.bottom_navigation_style_key,
            R.string.autoplay_key,
            R.string.minimize_on_exit_key,
            R.string.start_main_player_fullscreen_key,
            R.string.use_external_video_player_key,
            R.string.enable_watch_history_key,
            R.string.feed_use_dedicated_fetch_method_key
        ).map(context::getString) + listOf("home_startup_tab_json", "github_star_prompt_completed", IncognitoMode.KEY, KEY_MAIN_PAGE_CHANGE, KEY_THEME_CHANGE, FeedScope.ALL_PLATFORMS_KEY)
        savedPreferences = keys.associateWith { preferences.all[it] }
        preferences.edit()
            .remove("home_startup_tab_json")
            .putBoolean("github_star_prompt_completed", true)
            .putBoolean(KEY_MAIN_PAGE_CHANGE, false).putBoolean(KEY_THEME_CHANGE, false)
            .putBoolean(key(R.string.main_tabs_position_key), true)
            .putString(key(R.string.tablet_mode_key), key(R.string.tablet_mode_off_key))
            .putString(key(R.string.bottom_navigation_style_key), "classic")
            .putString(key(R.string.autoplay_key), key(R.string.autoplay_always_key))
            .putString(key(R.string.minimize_on_exit_key), key(R.string.minimize_on_exit_background_key))
            .putBoolean(key(R.string.start_main_player_fullscreen_key), false)
            .putBoolean(key(R.string.use_external_video_player_key), false)
            .putBoolean(key(R.string.enable_watch_history_key), true)
            .putBoolean(IncognitoMode.KEY, false).commit()
        // Position two starts outside the pager's retained neighbor, so its first visit is real creation.
        TabsManager.getManager(context).saveTabs(listOf(Tab.Type.BLANK.tab, Tab.Type.BOOKMARKS.tab, Tab.Type.HISTORY.tab))
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        database = Room.databaseBuilder(context, AppDatabase::class.java, databaseName)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING).build()
        synchronized(NewPipeDatabase::class.java) {
            previousDatabase = databaseField.get(null)
            databaseField.set(null, database)
            databaseInstalled = true
        }
        profile = ProfileManager.getActiveProfileId(context)
        seedHistory()
        video.writeBytes(Base64.decode(instrumentation.context.assets.open("native-pip/portrait.mp4.base64").use { it.readBytes() }, Base64.DEFAULT))
    }

    @After
    fun restoreHistoryAndNavigation() {
        if (databaseInstalled) {
            synchronized(NewPipeDatabase::class.java) { databaseField.set(null, previousDatabase) }
        }
        if (::database.isInitialized) database.close()
        context.deleteDatabase(databaseName)
        video.delete()
        if (::savedPreferences.isInitialized) {
            preferences.edit().apply {
                savedPreferences.forEach { (key, value) ->
                    when (value) {
                        is String -> putString(key, value)
                        is Boolean -> putBoolean(key, value)
                        else -> remove(key)
                    }
                }
            }.commit()
        }
    }

    /**
     * Opt-in: the reporter's 67k-entry, six-tab workload is deliberately larger than
     * the ordinary CI smoke test. Run with historyMemoryStress=true.
     */
    @Test(timeout = 240_000)
    fun historySixTabLargeLibraryMemoryStress() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Explicitly opt into the large-history stress workload", args.getString("historyMemoryStress") == "true")
        require(streamCount == 67_000) { "Set historyNavigationStreams=67000 for the matched workload" }
        exerciseSixTabMemoryStress(playback = args.getString("historyMemoryPlayback") == "true")
    }

    /** Opt-in physical-device soak; excluded from the ordinary short CI workload. */
    @Test(timeout = 3_900_000)
    fun historySixTabActivePlaybackMemorySoak() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Explicitly opt into the sustained memory soak", args.getString("historyMemorySoak") == "true")
        require(streamCount == 67_000) { "Set historyNavigationStreams=67000 for the matched workload" }
        val minutes = (args.getString("historyMemorySoakMinutes") ?: "30").toInt()
        require(minutes == 30 || minutes == 60) { "historyMemorySoakMinutes must be 30 or 60" }
        exerciseSixTabMemoryStress(playback = true, soakMinutes = minutes)
    }

    private fun exerciseSixTabMemoryStress(playback: Boolean, soakMinutes: Int = 0) {
        val soak = soakMinutes > 0
        preferences.edit().putBoolean(key(R.string.main_tabs_position_key), false).commit()
        TabsManager.getManager(context).saveTabs(
            listOf(
                Tab.Type.BLANK.tab,
                Tab.Type.SUBSCRIPTIONS.tab,
                Tab.Type.BOOKMARKS.tab,
                Tab.Type.FEED.tab,
                Tab.Type.RECOMMENDATIONS.tab,
                Tab.Type.HISTORY.tab
            )
        )
        val name = when {
            soak -> "six-tabs-playing-soak-${soakMinutes}m"
            playback -> "six-tabs-playing"
            else -> "six-tabs-idle"
        }
        HistoryNavigationTrace(context, name).use { trace ->
            trace.event("streams=$streamCount tabs=6 playback=$playback soak=$soak soak_minutes=$soakMinutes")
            trace.memory("before Activity")
            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)).use { owner ->
                try {
                    await(owner, trace, "six scrollable Home tabs") { activity ->
                        activity.findViewById<TabLayout>(R.id.main_tab_layout)?.let {
                            it.isShown && it.tabCount == 6 && it.selectedTabPosition == 0
                        } == true
                    }
                    trace.memory("initial Home")
                    if (playback) startPlayback(owner, trace)
                    trace.beginNavigation()
                    selectStressTab(owner, trace, 5)
                    awaitHistory(owner, trace, "first large History", 5)
                    trace.memory("first full History")
                    val soakStart = SystemClock.uptimeMillis()
                    val soakDeadline = soakStart + soakMinutes * 60_000L
                    var round = 0
                    while (round < 4 || (soak && SystemClock.uptimeMillis() < soakDeadline)) {
                        val roundStart = SystemClock.uptimeMillis()
                        trace.phase("six-tab rapid navigation round ${round + 1}")
                        for (tab in listOf(0, 5, 1, 4, 2, 5, 3, 0)) {
                            selectStressTab(owner, trace, tab)
                            SystemClock.sleep(25)
                        }
                        trace.memory("round ${round + 1} away from History")
                        selectStressTab(owner, trace, 5)
                        awaitHistory(owner, trace, "large History after round ${round + 1}", 5)
                        trace.memory("round ${round + 1} full History")
                        if (playback) assertPlaybackAdvances(owner, trace)
                        round++
                        if (soak) {
                            // Keep playback active between rounds without spinning the instrumentation thread.
                            val nextRound = minOf(roundStart + 30_000L, soakDeadline)
                            SystemClock.sleep((nextRound - SystemClock.uptimeMillis()).coerceAtLeast(0))
                        }
                    }
                    if (soak) {
                        assertPlaybackAdvances(owner, trace)
                        trace.memory("end of active playback soak")
                        val elapsed = SystemClock.uptimeMillis() - soakStart
                        assertTrue("Soak ended before the requested duration", elapsed >= soakMinutes * 60_000L)
                        trace.event("soak_finished requested_minutes=$soakMinutes active_elapsed_ms=$elapsed rounds=$round")
                    }
                    if (!soak) verifyDeepHistoryReturns(owner, trace, playback)
                    selectStressTab(owner, trace, 0)
                    await(owner, trace, "History view retired") { activity ->
                        home(activity).childFragmentManager.fragments.none { it is StatisticsPlaylistFragment && it.view != null }
                    }
                    SystemClock.sleep(2_000)
                    trace.memory("settled away from History")
                    assertTrue("Main thread stopped responding: ${trace.summary()}", trace.maximumMainDelayMillis() < 5_000)
                } catch (failure: Throwable) {
                    trace.dumpThreads(failure.toString())
                    throw failure
                } finally {
                    onActivity(owner, trace) {
                        PlayerHolder.getInstance().stopService()
                        it.finish()
                    }
                }
            }
            trace.memory("after Activity close")
        }
    }

    private fun verifyDeepHistoryReturns(owner: ActivityScenario<MainActivity>, trace: HistoryNavigationTrace, playback: Boolean) {
        val index = streamCount / 2
        fun list(activity: MainActivity): RecyclerView? = home(activity).childFragmentManager.fragments
            .filterIsInstance<StatisticsPlaylistFragment>().singleOrNull { it.isResumed }?.view?.findViewById(R.id.items_list)

        onActivity(owner, trace) { activity ->
            val history = requireNotNull(list(activity))
            val adapter = history.adapter as LocalItemListAdapter
            history.scrollToPosition(adapter.getAdapterPositionForItemIndex(index))
        }
        // A window of placeholders can be visible before the metadata is ready.
        // Require an attached, populated row and keep its identity across view recreation.
        var anchor: Long? = null
        fun awaitBoundRow() {
            await(owner, trace, "bound History item $index, expected stream $anchor") { activity ->
                val history = list(activity) ?: return@await false
                val adapter = history.adapter as? LocalItemListAdapter ?: return@await false
                val position = adapter.getAdapterPositionForItemIndex(index)
                val row = history.findViewHolderForAdapterPosition(position)?.itemView ?: return@await false
                val item = adapter.getItemAt(index) as? StreamStatisticsEntry ?: return@await false
                val label = row.findViewById<TextView>(R.id.itemVideoTitleView)
                if (!row.getLocalVisibleRect(Rect()) || label.text.toString() != item.streamEntity.title) return@await false
                if (anchor == null) anchor = item.streamId
                item.streamId == anchor && !history.isComputingLayout && !history.isLayoutRequested
            }
        }
        awaitBoundRow()
        for (away in listOf(4, 0, 4, 0)) {
            selectStressTab(owner, trace, away)
            await(owner, trace, "left History for tab $away") { activity ->
                val main = home(activity)
                val history = main.childFragmentManager.fragments.filterIsInstance<StatisticsPlaylistFragment>()
                val settled = activity.findViewById<ViewPager>(R.id.pager).currentItem == away && history.none { it.isResumed }
                settled && (away != 0 || history.none { it.view != null })
            }
            val start = SystemClock.elapsedRealtime()
            selectStressTab(owner, trace, 5)
            awaitHistory(owner, trace, "History return from $away", 5)
            awaitBoundRow()
            val elapsed = SystemClock.elapsedRealtime() - start
            trace.event("history_return from=$away index=$index stream=$anchor ready_ms=$elapsed")
            assertTrue("History return from tab $away took ${elapsed}ms, ${trace.summary()}", elapsed < 5_000)
        }
        if (playback) assertPlaybackAdvances(owner, trace)
    }

    private fun selectStressTab(scenario: ActivityScenario<MainActivity>, trace: HistoryNavigationTrace, position: Int) {
        onActivity(scenario, trace) { activity ->
            val tabs = activity.findViewById<TabLayout>(R.id.main_tab_layout)
            requireNotNull(tabs.getTabAt(position)).select()
            assertEquals(position, activity.findViewById<ViewPager>(R.id.pager).currentItem)
            if (position == 5) observeHistoryLayout(activity, trace)
        }
    }

    @Test(timeout = 120_000)
    fun privatePlaybackQueueDoesNotPersistAfterLeavingIncognito() {
        val publicFile = File(context.cacheDir, "history-public-${UUID.randomUUID()}.mp4")
        video.copyTo(publicFile)
        IncognitoMode.setEnabled(context, true)
        try {
            HistoryNavigationTrace(context, "incognito-playback-transition").use { trace ->
                ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)).use { owner ->
                    try {
                        startPlayback(owner, trace)
                        lateinit var privateItem: PlayQueueItem
                        onActivity(owner, trace) {
                            val player = PlayerHolder.getInstance().player.get()
                            privateItem = requireNotNull(player.currentItem)
                            assertTrue(player.isPlaybackHistoryPrivate())
                            IncognitoMode.setEnabled(context, false)
                            assertTrue("Leaving incognito must not publish the active queue", player.isPlaybackHistoryPrivate())
                            player.registerStreamViewed()
                            player.saveStreamProgressStateCompleted()
                        }
                        val publicItem = PlayQueueItem.localMedia("Public fixture", publicFile.toURI().toString(), 8, "", "", "", "video/mp4", -1, true, null)
                        onActivity(owner, trace) { activity ->
                            NavigationHelper.playOnMainPlayer(activity, LocalMediaPlayQueue(listOf(publicItem), 0))
                        }
                        await(owner, trace, "public queue prepared") {
                            val player = PlayerHolder.getInstance().player.orElse(null)
                            player?.currentItem?.url == publicItem.url && player.getExoPlayer()?.isPlaying == true
                        }
                        onActivity(owner, trace) {
                            val player = PlayerHolder.getInstance().player.get()
                            assertFalse("A different explicit public queue should persist normally", player.isPlaybackHistoryPrivate())
                            player.registerStreamViewed()
                            player.saveStreamProgressStateCompleted()
                        }

                        val deadline = SystemClock.uptimeMillis() + 10_000
                        var publicSaved = false
                        while (!publicSaved && SystemClock.uptimeMillis() < deadline) {
                            val stream = database.streamDAO().getStreamDirect(publicItem.serviceId, publicItem.url)
                            publicSaved = stream != null &&
                                database.streamStateDAO().getStateDirectForProfile(profile, stream.uid) != null &&
                                database.streamHistoryDAO().getLatestEntryForProfile(profile, stream.uid) != null
                            if (!publicSaved) SystemClock.sleep(50)
                        }
                        assertTrue("Public queue history and progress should be written", publicSaved)
                        val privateStream = database.streamDAO().getStreamDirect(privateItem.serviceId, privateItem.url)
                        if (privateStream != null) {
                            assertNull(database.streamStateDAO().getStateDirectForProfile(profile, privateStream.uid))
                            assertNull(database.streamHistoryDAO().getLatestEntryForProfile(profile, privateStream.uid))
                        }
                    } finally {
                        onActivity(owner, trace) {
                            PlayerHolder.getInstance().stopService()
                            it.finish()
                        }
                    }
                }
            }
        } finally {
            IncognitoMode.setEnabled(context, false)
            publicFile.delete()
        }
    }

    @Test(timeout = 120_000)
    fun historyPagerSurvivesRapidVisitsWithoutPlayback() = exerciseHome(playback = false)

    @Test(timeout = 120_000)
    fun historyPagerSurvivesRapidVisitsWithActivePlayback() = exerciseHome(playback = true)

    @Test(timeout = 120_000)
    fun historyPagerSurvivesImmediatePlaybackStart() = exerciseHome(playback = true, immediate = true)

    @Test(timeout = 120_000)
    fun historyPagerSurvivesRefreshWhileExtractorIsInFlight() {
        val feedUrl = "https://shows.example/history-refresh.xml"
        val subscriptionId = database.subscriptionDAO().insert(
            SubscriptionEntity(
                serviceId = ServiceList.Podcasts.serviceId,
                url = RssLinks.channelUrl(feedUrl),
                name = "History overlap fixture",
                profileId = profile
            )
        )
        preferences.edit()
            .putBoolean(FeedScope.ALL_PLATFORMS_KEY, true)
            .putBoolean(key(R.string.feed_use_dedicated_fetch_method_key), true)
            .commit()
        TabsManager.getManager(context).saveTabs(listOf(Tab.Type.FEED.tab, Tab.Type.BOOKMARKS.tab, Tab.Type.HISTORY.tab))
        val originalDownloader = NewPipe.getDownloader()
        val localization = NewPipe.getPreferredLocalization()
        val country = NewPipe.getPreferredContentCountry()
        val originalStorage = RssEpisodeStorage.setFactory {
            object : RssEpisodeStore {
                override fun load(feedUrl: String, episodeId: String): RssEpisodeSnapshot? = null
                override fun save(feed: RssFeed) = Unit
            }
        }
        val requested = CountDownLatch(1)
        val release = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val scope = FeedScope.forFeeds(context)
        FeedEventManager.reset(scope, profile)
        val events = FeedEventManager.events(scope, profile).subscribe { event ->
            if (event is FeedEventManager.Event.SuccessResultEvent ||
                event is FeedEventManager.Event.ErrorResultEvent
            ) {
                completed.countDown()
            }
        }
        val date = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(
            java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)
        )
        val xml = """<rss version="2.0"><channel><title>History overlap fixture</title>
            <item><guid>history-overlap</guid><title>Refreshed episode</title><pubDate>$date</pubDate>
            <enclosure url="https://media.example/history.mp3" type="audio/mpeg" length="100"/></item>
            </channel></rss>"""
        NewPipe.init(
            object : Downloader() {
                override fun execute(request: Request): Response = throw AssertionError("Unexpected buffered request in refresh fixture")

                override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall = throw AssertionError("Unexpected async request in refresh fixture")

                override fun getStreaming(url: String, headers: Map<String, List<String>>?, localization: Localization?): StreamingResponse {
                    assertEquals(feedUrl, url)
                    requested.countDown()
                    assertTrue("Refresh fixture was not released", release.await(20, TimeUnit.SECONDS))
                    return StreamingResponse(200, mapOf("Content-Type" to listOf("application/rss+xml")), xml.byteInputStream(), url)
                }
            },
            localization,
            country
        )
        try {
            HistoryNavigationTrace(context, "refresh-overlap").use { trace ->
                var scenario: ActivityScenario<MainActivity>? = null
                try {
                    val owner = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)).also { scenario = it }
                    await(owner, trace, "initial feed") { activity ->
                        activity.findViewById<ViewPager>(R.id.pager)?.currentItem == 0 &&
                            home(activity).childFragmentManager.fragments.filterIsInstance<FeedFragment>().any { it.isResumed && it.view != null }
                    }
                    trace.beginNavigation()
                    trace.phase("refresh then immediately open History")
                    onActivity(owner, trace) { activity ->
                        home(activity).childFragmentManager.fragments.filterIsInstance<FeedFragment>().single { it.isResumed }.reloadContent()
                    }
                    selectTab(owner, trace, HISTORY_TAB)
                    assertTrue("Real feed extraction must have started", requested.await(10, TimeUnit.SECONDS))
                    release.countDown()
                    awaitHistory(owner, trace, "History while refresh completes")
                    assertTrue("Refresh did not complete", completed.await(20, TimeUnit.SECONDS))
                    assertTrue("Refresh must persist its episode", database.feedDAO().getMemberships(subscriptionId).isNotEmpty())
                    await(owner, trace, "History owns toolbar after feed refresh") { activity ->
                        val actionBar = activity.supportActionBar
                        actionBar?.title?.toString() == activity.getString(R.string.title_activity_history) &&
                            actionBar?.customView?.id != R.id.feed_group_toolbar
                    }
                    assertTrue("Main thread stopped responding: ${trace.summary()}", trace.maximumMainDelayMillis() < 5_000)
                } catch (failure: Throwable) {
                    trace.dumpThreads(failure.toString())
                    throw failure
                } finally {
                    release.countDown()
                    context.stopService(Intent(context, FeedLoadService::class.java))
                    scenario?.close()
                }
            }
        } finally {
            release.countDown()
            events.dispose()
            context.stopService(Intent(context, FeedLoadService::class.java))
            instrumentation.waitForIdleSync()
            NewPipe.init(originalDownloader, localization, country)
            RssEpisodeStorage.setFactory(originalStorage)
            FeedEventManager.reset(scope, profile)
        }
    }

    private fun exerciseHome(playback: Boolean, immediate: Boolean = false) {
        val name = when {
            immediate -> "playback-start-overlap"
            playback -> "playing"
            else -> "idle"
        }
        HistoryNavigationTrace(context, name).use { trace ->
            var scenario: ActivityScenario<MainActivity>? = null
            try {
                trace.event("streams=$streamCount playback=$playback; fresh Activity, not a process-cold launch")
                val owner = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)).also { scenario = it }
                await(owner, trace, "initial Home") { activity ->
                    activity.findViewById<View>(R.id.main_bottom_navigation)?.isShown == true &&
                        activity.findViewById<ViewPager>(R.id.pager)?.currentItem == 0
                }
                onActivity(owner, trace) { activity ->
                    activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    assertTrue(home(activity).childFragmentManager.fragments.none { it is StatisticsPlaylistFragment && it.view != null })
                }
                if (immediate) {
                    trace.beginNavigation()
                    startPlayback(owner, trace) {
                        trace.phase("History before playback is ready")
                        selectTab(owner, trace, HISTORY_TAB)
                    }
                } else {
                    if (playback) startPlayback(owner, trace)
                    trace.beginNavigation()
                    trace.phase("first History creation")
                    selectTab(owner, trace, HISTORY_TAB)
                }
                awaitHistory(owner, trace, "first History layout")
                if (playback) assertPlaybackAdvances(owner, trace)

                trace.phase("rapid retained and recreated History visits")
                // The middle page retains History; the first page destroys its view. Do not wait for
                // complete data or idle animations between taps: late results must cross real lifecycle changes.
                repeat(4) {
                    for (tab in listOf(0, HISTORY_TAB, 1, HISTORY_TAB)) {
                        selectTab(owner, trace, tab)
                        SystemClock.sleep(25)
                    }
                }
                awaitHistory(owner, trace, "History after rapid visits")
                if (playback) assertPlaybackAdvances(owner, trace)

                trace.phase("warm Activity resume")
                owner.moveToState(Lifecycle.State.STARTED)
                owner.moveToState(Lifecycle.State.RESUMED)
                awaitHistory(owner, trace, "History after resume")

                trace.phase("Activity recreation while History is selected")
                owner.recreate()
                awaitHistory(owner, trace, "History after recreation")
                if (playback) assertPlaybackAdvances(owner, trace)
                trace.event("verified ${trace.summary()}")
                assertTrue("Main thread stopped responding during navigation: ${trace.summary()}", trace.maximumMainDelayMillis() < 5_000)
            } catch (failure: Throwable) {
                trace.dumpThreads(failure.toString())
                throw failure
            } finally {
                scenario?.let { owner ->
                    onActivity(owner, trace) { activity ->
                        PlayerHolder.getInstance().stopService()
                        activity.finish()
                    }
                    owner.close()
                }
            }
        }
    }

    private fun startPlayback(
        scenario: ActivityScenario<MainActivity>,
        trace: HistoryNavigationTrace,
        afterRequest: () -> Unit = {}
    ) {
        trace.phase("start local video")
        onActivity(scenario, trace) { activity ->
            val item = PlayQueueItem.localMedia("History navigation fixture", video.toURI().toString(), 8, "", "", "", "video/mp4", -1, true, null)
            NavigationHelper.playOnMainPlayer(activity, LocalMediaPlayQueue(listOf(item), 0))
        }
        afterRequest()
        await(scenario, trace, "active native playback") {
            val player = PlayerHolder.getInstance().player.orElse(null)
            val engine = player?.getExoPlayer()
            if (player?.playQueue?.item?.url != video.toURI().toString() || engine == null) return@await false
            engine.repeatMode = Media3Player.REPEAT_MODE_ONE
            engine.isPlaying
        }
        onActivity(scenario, trace) { activity ->
            BottomSheetBehavior.from(activity.findViewById<View>(R.id.fragment_player_holder)).state = BottomSheetBehavior.STATE_COLLAPSED
        }
        await(scenario, trace, "collapsed playing miniplayer") { activity ->
            BottomSheetBehavior.from(activity.findViewById<View>(R.id.fragment_player_holder)).state == BottomSheetBehavior.STATE_COLLAPSED
        }
    }

    private fun assertPlaybackAdvances(scenario: ActivityScenario<MainActivity>, trace: HistoryNavigationTrace) {
        var position = 0L
        var previousState = ""
        fun playbackReady(): Boolean {
            val player = PlayerHolder.getInstance().player.orElse(null)
            val engine = player?.getExoPlayer()
            val state = "queue=${player?.playQueue?.item?.url} state=${engine?.playbackState} " +
                "playWhenReady=${engine?.playWhenReady} suppression=${engine?.playbackSuppressionReason} " +
                "playing=${engine?.isPlaying} error=${engine?.playerError}"
            if (state != previousState) {
                trace.event("playback $state")
                previousState = state
            }
            if (engine == null) return false
            assertEquals("Navigation must preserve the fixture queue", video.toURI().toString(), player.playQueue?.item?.url)
            assertNull("Navigation must not fail playback: $state", engine.playerError)
            assertTrue("Navigation must not pause playback: $state", engine.playWhenReady)
            return engine.isPlaying
        }
        // Reattaching the video surface can briefly buffer. Preserve play intent throughout,
        // then require real position advancement without sending a play/resume command.
        await(scenario, trace, "playback ready after navigation") {
            playbackReady().also { ready ->
                if (ready) position = PlayerHolder.getInstance().player.get().exoPlayer.currentPosition
            }
        }
        await(scenario, trace, "playback position advancing") {
            playbackReady() && PlayerHolder.getInstance().player.get().exoPlayer.currentPosition != position
        }
    }

    private fun selectTab(scenario: ActivityScenario<MainActivity>, trace: HistoryNavigationTrace, position: Int) {
        onActivity(scenario, trace) { activity ->
            val navigation = activity.findViewById<NavigationBarView>(R.id.main_bottom_navigation)
            val item = navigation.findViewById<View>(navigation.menu.getItem(position).itemId)
            assertTrue("Tap the actual Home navigation control", item.performClick())
            assertEquals(position, activity.findViewById<ViewPager>(R.id.pager).currentItem)
            if (position == HISTORY_TAB) observeHistoryLayout(activity, trace)
        }
    }

    private fun observeHistoryLayout(activity: MainActivity, trace: HistoryNavigationTrace) {
        val history = home(activity).childFragmentManager.fragments.filterIsInstance<StatisticsPlaylistFragment>().singleOrNull { it.view != null } ?: return
        val list = history.requireView().findViewById<RecyclerView>(R.id.items_list)
        val selectedAt = SystemClock.uptimeMillis()
        list.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            private var previousCount = -1
            override fun onPreDraw(): Boolean {
                val count = (list.adapter as? LocalItemListAdapter)?.logicalItemCount ?: 0
                if (count != previousCount && count > 0 && list.childCount > 0) {
                    previousCount = count
                    trace.event("history_layout_ms=${SystemClock.uptimeMillis() - selectedAt} rows=$count children=${list.childCount} resumed=${history.isResumed}")
                }
                if (count >= streamCount) list.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    private fun awaitHistory(
        scenario: ActivityScenario<MainActivity>,
        trace: HistoryNavigationTrace,
        description: String,
        tabPosition: Int = HISTORY_TAB
    ) {
        await(scenario, trace, description) { activity ->
            val main = home(activity)
            val history = main.childFragmentManager.fragments.filterIsInstance<StatisticsPlaylistFragment>().singleOrNull { it.isResumed }
            val list = history?.view?.findViewById<RecyclerView>(R.id.items_list)
            val count = (list?.adapter as? LocalItemListAdapter)?.logicalItemCount ?: 0
            val resident = (list?.adapter as? LocalItemListAdapter)?.residentItemCount ?: 0
            val ready = count >= streamCount && resident > 0 && list != null && list.childCount > 0 && list.height > 0
            if (ready) {
                assertSame("History must belong to the Home pager, not a direct fragment host", main, history!!.parentFragment)
                assertEquals(tabPosition, activity.findViewById<ViewPager>(R.id.pager).currentItem)
                assertTrue("History must retain only bounded metadata windows", resident <= HistoryPagedDisplay.PAGE_SIZE * HistoryPagedDisplay.MAX_WINDOWS)
                assertTrue("History must keep recycling offscreen rows", list!!.childCount < HistoryRecordManager.INITIAL_HISTORY_SIZE)
                assertTrue(list.height <= activity.findViewById<ViewPager>(R.id.pager).height)
                assertFalse(history.isRemoving)
            }
            ready
        }
    }

    private fun await(scenario: ActivityScenario<MainActivity>, trace: HistoryNavigationTrace, description: String, condition: (MainActivity) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 20_000
        do {
            var ready = false
            onActivity(scenario, trace) { ready = condition(it) }
            if (ready) return
            SystemClock.sleep(25)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("Timed out waiting for $description; ${trace.summary()}")
    }

    private fun onActivity(scenario: ActivityScenario<MainActivity>, trace: HistoryNavigationTrace, action: (MainActivity) -> Unit) {
        val done = CountDownLatch(1)
        val failure = AtomicReference<Throwable>()
        Handler(Looper.getMainLooper()).post {
            try {
                scenario.onActivity(action)
            } catch (error: Throwable) {
                failure.set(error)
            } finally {
                done.countDown()
            }
        }
        if (!done.await(10, TimeUnit.SECONDS)) {
            trace.dumpThreads("Main-thread action timed out")
            throw AssertionError("Main-thread action timed out; ${trace.summary()}")
        }
        failure.get()?.let { throw it }
    }

    private fun seedHistory() {
        val sqlite = database.openHelper.writableDatabase
        sqlite.compileStatement("INSERT INTO streams (uid, service_id, url, title, stream_type, duration, uploader) VALUES (?, 0, ?, ?, 'VIDEO_STREAM', 600, 'History navigation fixture')").use { stream ->
            sqlite.compileStatement("INSERT INTO stream_history (stream_id, access_date, repeat_count, profile_id) VALUES (?, ?, 1, ?)").use { history ->
                database.runInTransaction {
                    for (id in 1..streamCount) {
                        stream.bindLong(1, id.toLong())
                        stream.bindString(2, "https://example.com/history-navigation/$id")
                        stream.bindString(3, "History navigation video $id")
                        stream.executeInsert()
                        history.bindLong(1, id.toLong())
                        history.bindLong(2, 1_750_000_000_000L - id * 1_000L)
                        history.bindString(3, profile)
                        history.executeInsert()
                    }
                }
            }
        }
    }

    private fun home(activity: MainActivity) = activity.supportFragmentManager.findFragmentById(R.id.fragment_holder) as MainFragment
    private fun key(resource: Int) = context.getString(resource)

    companion object {
        private const val HISTORY_TAB = 2
    }
}
