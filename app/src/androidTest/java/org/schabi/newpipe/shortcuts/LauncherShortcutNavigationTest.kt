/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.shortcuts

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.viewpager.widget.ViewPager
import com.google.android.material.bottomsheet.BottomSheetBehavior
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.database.playlist.model.PlaylistEntity
import org.schabi.newpipe.fragments.MainFragment
import org.schabi.newpipe.fragments.detail.VideoDetailFragment
import org.schabi.newpipe.local.playlist.LocalPlaylistFragment
import org.schabi.newpipe.local.tv.LiveTvFragment
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.settings.tabs.Tab
import org.schabi.newpipe.settings.tabs.TabsManager
import org.schabi.newpipe.testUtil.TestDatabase

class LauncherShortcutNavigationTest {
    @get:Rule val database = TestDatabase()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val changelog = context.getSharedPreferences("changelog", Context.MODE_PRIVATE)
    private lateinit var previousPreferences: Map<String, Any?>
    private var previousRelease: Int? = null
    private lateinit var originalProfile: String
    private lateinit var profile: String

    @Before
    fun setUp() {
        previousPreferences = listOf(context.getString(R.string.saved_tabs_key), "home_startup_tab_json", "github_star_prompt_completed")
            .associateWith { preferences.all[it] }
        previousRelease = changelog.all["last_seen_release"] as? Int
        preferences.edit().remove("home_startup_tab_json").putBoolean("github_star_prompt_completed", true).commit()
        changelog.edit().putInt("last_seen_release", Int.MAX_VALUE).commit()
        originalProfile = ProfileManager.getActiveProfileId(context)
        profile = requireNotNull(ProfileManager.createProfile(context, "Shortcut navigation fixture")).id
        assertTrue(ProfileManager.setActiveProfile(context, profile))
        TabsManager.getManager(context).saveTabs(listOf(Tab.Type.BLANK.tab))
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @After
    fun tearDown() {
        ProfileManager.setActiveProfile(context, originalProfile)
        ProfileManager.deleteProfile(context, profile)
        preferences.edit().apply {
            previousPreferences.forEach { (key, value) ->
                when (value) {
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                    else -> remove(key)
                }
            }
        }.commit()
        changelog.edit().apply {
            previousRelease?.let { putInt("last_seen_release", it) } ?: remove("last_seen_release")
        }.commit()
    }

    @Test(timeout = 60_000)
    fun shortcutsRouteColdAndRunningActivityWithoutAnInMemoryQueueOrProfileSwitch() {
        val tv = LauncherShortcutTarget.tvPage(context)
        val playlistId = database.database.playlistDAO().insert(
            PlaylistEntity(name = "Shortcut playlist", isThumbnailPermanent = false, thumbnailStreamId = -1, displayIndex = 0, profileId = profile)
        )
        val playlist = LauncherShortcutTarget.localPlaylist(playlistId, "Shortcut playlist")
        val store = LauncherShortcutStore(context)
        assertTrue(store.save(profile, tv))
        assertTrue(store.save(profile, playlist))

        ActivityScenario.launch<MainActivity>(intent(tv)).use { scenario ->
            try {
                awaitScreen(scenario, LiveTvFragment::class.java)
                scenario.onActivity { it.startActivity(intent(playlist)) }
                awaitScreen(scenario, LocalPlaylistFragment::class.java)
                var backStackBeforeRecreation = 0
                scenario.onActivity { activity ->
                    assertEquals(profile, ProfileManager.getActiveProfileId(activity))
                    assertFalse(activity.intent.hasExtra(LauncherShortcuts.EXTRA_ID))
                    assertFalse(LauncherShortcuts.isShortcutIntent(activity.intent))
                    backStackBeforeRecreation = activity.supportFragmentManager.backStackEntryCount
                }
                scenario.recreate()
                awaitScreen(scenario, LocalPlaylistFragment::class.java)
                scenario.onActivity { activity ->
                    assertEquals(profile, ProfileManager.getActiveProfileId(activity))
                    assertEquals(backStackBeforeRecreation, activity.supportFragmentManager.backStackEntryCount)
                    assertFalse(LauncherShortcuts.handleIntent(activity, activity.intent))
                    activity.startActivity(intent(tv))
                }
                awaitScreen(scenario, LiveTvFragment::class.java)
            } finally {
                scenario.onActivity { it.finish() }
            }
        }
    }

    @Test(timeout = 60_000)
    fun userTabRoundTripCancelsDelayedLookupEvenWhenTheSnapshotMatchesAgain() {
        TabsManager.getManager(context).saveTabs(listOf(Tab.Type.BLANK.tab, Tab.Type.SUBSCRIPTIONS.tab))
        val target = LauncherShortcutTarget.tvPage(context)
        assertTrue(LauncherShortcutStore(context).save(profile, target))
        val resolving = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val release = CompletableDeferred<Unit>()
        val preparations = AtomicInteger()
        val dispatches = AtomicInteger()
        var navigation: Job? = null
        ActivityScenario.launch<MainActivity>(intent(target).apply { removeExtra(LauncherShortcuts.EXTRA_ID) }).use { scenario ->
            try {
                awaitScreen(scenario, MainFragment::class.java)
                scenario.onActivity { activity ->
                    activity.findViewById<ViewPager>(R.id.pager).setCurrentItem(0, false)
                    val request = intent(target)
                    activity.intent = request
                    navigation = LauncherShortcuts.beginNavigation(
                        activity,
                        request,
                        resolve = { owner, id ->
                            resolving.countDown()
                            release.await()
                            LauncherShortcuts.lookup(owner, id)
                        },
                        prepareDestination = { _, _ ->
                            val dispatch: () -> Unit = {
                                dispatches.incrementAndGet()
                                Unit
                            }
                            preparations.incrementAndGet()
                            dispatch
                        }
                    ).also { it.invokeOnCompletion { completed.countDown() } }
                }
                assertTrue("Shortcut lookup did not reach its barrier", resolving.await(10, TimeUnit.SECONDS))
                scenario.onActivity { activity ->
                    val pager = activity.findViewById<ViewPager>(R.id.pager)
                    // Dispatch real input to the Activity: the final page/view snapshot is
                    // deliberately unchanged, so only irreversible request invalidation works.
                    dispatchCancelledTouch(activity)
                    pager.setCurrentItem(1, false)
                    assertEquals(1, pager.currentItem)
                    pager.setCurrentItem(0, false)
                }
                release.complete(Unit)
                assertTrue("Shortcut lookup did not finish", completed.await(10, TimeUnit.SECONDS))
                assertFalse(navigation!!.isCancelled)
                assertEquals(0, preparations.get())
                assertEquals(0, dispatches.get())
                scenario.onActivity { activity ->
                    assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_holder) is MainFragment)
                    assertEquals(0, activity.findViewById<ViewPager>(R.id.pager).currentItem)
                }
            } finally {
                release.complete(Unit)
                navigation?.cancel()
                scenario.onActivity { it.finish() }
            }
        }
    }

    @Test(timeout = 60_000)
    fun openingAnExistingPlayerCancelsPreparedShortcutBeforeNavigationOrPlaybackDispatch() {
        val target = LauncherShortcutTarget.tvPage(context)
        assertTrue(LauncherShortcutStore(context).save(profile, target))
        val preparing = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val release = CompletableDeferred<Unit>()
        val dispatches = AtomicInteger()
        var navigation: Job? = null
        ActivityScenario.launch<MainActivity>(intent(target).apply { removeExtra(LauncherShortcuts.EXTRA_ID) }).use { scenario ->
            try {
                awaitScreen(scenario, MainFragment::class.java)
                lateinit var detail: VideoDetailFragment
                scenario.onActivity { activity ->
                    detail = VideoDetailFragment.getInstanceInCollapsedState()
                    activity.supportFragmentManager.beginTransaction().replace(R.id.fragment_player_holder, detail).commitNow()
                }
                await(scenario, "Player sheet did not collapse") { sheet(it).state == BottomSheetBehavior.STATE_COLLAPSED }
                scenario.onActivity { activity ->
                    val request = intent(target)
                    activity.intent = request
                    navigation = LauncherShortcuts.beginNavigation(
                        activity,
                        request,
                        prepareDestination = { _, _ ->
                            val dispatch: () -> Unit = {
                                dispatches.incrementAndGet()
                                Unit
                            }
                            preparing.countDown()
                            release.await()
                            dispatch
                        }
                    ).also { it.invokeOnCompletion { completed.countDown() } }
                }
                assertTrue("Shortcut preparation did not reach its barrier", preparing.await(10, TimeUnit.SECONDS))
                // Reusing the same player fragment must also invalidate the destination. No
                // touch is dispatched here, exercising the player snapshot independently.
                scenario.onActivity { sheet(it).state = BottomSheetBehavior.STATE_EXPANDED }
                await(scenario, "Player sheet did not expand") { sheet(it).state == BottomSheetBehavior.STATE_EXPANDED }
                release.complete(Unit)
                assertTrue("Shortcut preparation did not finish", completed.await(10, TimeUnit.SECONDS))
                assertFalse(navigation!!.isCancelled)
                assertEquals(0, dispatches.get())
                scenario.onActivity { activity ->
                    assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_holder) is MainFragment)
                    assertSame(detail, activity.supportFragmentManager.findFragmentById(R.id.fragment_player_holder))
                    assertEquals(BottomSheetBehavior.STATE_EXPANDED, sheet(activity).state)
                }
            } finally {
                release.complete(Unit)
                navigation?.cancel()
                scenario.onActivity { it.finish() }
            }
        }
    }

    private fun intent(target: LauncherShortcutTarget) = Intent(context, MainActivity::class.java)
        .setAction(LauncherShortcuts.ACTION_OPEN)
        .putExtra(LauncherShortcuts.EXTRA_ID, target.id(profile))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    private fun awaitScreen(scenario: ActivityScenario<MainActivity>, type: Class<*>) = await(scenario, "Shortcut did not open ${type.simpleName}") { type.isInstance(it.supportFragmentManager.findFragmentById(R.id.fragment_holder)) }

    private fun sheet(activity: MainActivity) = BottomSheetBehavior.from(activity.findViewById<View>(R.id.fragment_player_holder))

    private fun dispatchCancelledTouch(activity: MainActivity) {
        val time = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL).forEach { action ->
            val event = MotionEvent.obtain(time, time, action, 1f, 1f, 0)
            try {
                activity.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
    }

    private fun await(scenario: ActivityScenario<MainActivity>, message: String, condition: (MainActivity) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        do {
            var ready = false
            scenario.onActivity { activity ->
                activity.supportFragmentManager.executePendingTransactions()
                ready = condition(activity)
            }
            if (ready) return
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError(message)
    }
}
