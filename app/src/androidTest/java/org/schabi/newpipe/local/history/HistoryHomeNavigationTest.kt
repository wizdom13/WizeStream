/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.View
import android.view.ViewTreeObserver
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
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.fragments.MainFragment
import org.schabi.newpipe.local.LocalItemListAdapter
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
            R.string.enable_watch_history_key
        ).map(context::getString) + listOf("home_startup_tab_json", "github_star_prompt_completed", IncognitoMode.KEY, KEY_MAIN_PAGE_CHANGE, KEY_THEME_CHANGE)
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

    @Test(timeout = 120_000)
    fun historyPagerSurvivesRapidVisitsWithoutPlayback() = exerciseHome(playback = false)

    @Test(timeout = 120_000)
    fun historyPagerSurvivesRapidVisitsWithActivePlayback() = exerciseHome(playback = true)

    private fun exerciseHome(playback: Boolean) {
        HistoryNavigationTrace(context, if (playback) "playing" else "idle").use { trace ->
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
                if (playback) startPlayback(owner, trace)
                trace.beginNavigation()
                trace.phase("first History creation")
                selectTab(owner, trace, HISTORY_TAB)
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

    private fun startPlayback(scenario: ActivityScenario<MainActivity>, trace: HistoryNavigationTrace) {
        trace.phase("start local video")
        onActivity(scenario, trace) { activity ->
            val item = PlayQueueItem.localMedia("History navigation fixture", video.toURI().toString(), 8, "", "", "", "video/mp4", -1, true, null)
            NavigationHelper.playOnMainPlayer(activity, LocalMediaPlayQueue(listOf(item), 0))
        }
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
                val count = (list.adapter as? LocalItemListAdapter)?.itemsList?.size ?: 0
                if (count != previousCount && count > 0 && list.childCount > 0) {
                    previousCount = count
                    trace.event("history_layout_ms=${SystemClock.uptimeMillis() - selectedAt} rows=$count children=${list.childCount} resumed=${history.isResumed}")
                }
                if (count >= streamCount) list.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    private fun awaitHistory(scenario: ActivityScenario<MainActivity>, trace: HistoryNavigationTrace, description: String) {
        await(scenario, trace, description) { activity ->
            val main = home(activity)
            val history = main.childFragmentManager.fragments.filterIsInstance<StatisticsPlaylistFragment>().singleOrNull { it.isResumed }
            val list = history?.view?.findViewById<RecyclerView>(R.id.items_list)
            val count = (list?.adapter as? LocalItemListAdapter)?.itemsList?.size ?: 0
            val ready = count >= streamCount && list != null && list.childCount > 0 && list.height > 0
            if (ready) {
                assertSame("History must belong to the Home pager, not a direct fragment host", main, history!!.parentFragment)
                assertEquals(HISTORY_TAB, activity.findViewById<ViewPager>(R.id.pager).currentItem)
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
