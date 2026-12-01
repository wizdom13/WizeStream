/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.View
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.media3.common.Player as Media3Player
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.bottomsheet.BottomSheetBehavior
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.fragments.detail.VideoDetailFragment
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.util.NavigationHelper

/** Real service, decoder and retained detail fragment; media is an original local fixture. */
@RunWith(AndroidJUnit4::class)
class PlayerReconnectionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun closingTheMiniplayerDoesNotDisconnectTheNextPlaybackFromItsDetails() {
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val fullscreenKey = context.getString(R.string.start_main_player_fullscreen_key)
        val autoplayKey = context.getString(R.string.autoplay_key)
        val starPromptKey = "github_star_prompt_completed"
        val previousFullscreen = prefs.all[fullscreenKey] as? Boolean
        val previousAutoplay = prefs.all[autoplayKey] as? String
        val previousStarPrompt = prefs.all[starPromptKey] as? Boolean
        val changelog = context.getSharedPreferences("changelog", Context.MODE_PRIVATE)
        val previousSeenRelease = changelog.all["last_seen_release"] as? Int
        // The API 23 emulator exposes a metered network; this local fixture must not depend on
        // the normal Wi-Fi-only autoplay policy to create its initial playback session.
        prefs.edit().putBoolean(fullscreenKey, false).putString(autoplayKey, context.getString(R.string.autoplay_always_key)).putBoolean(starPromptKey, true).commit()
        changelog.edit().putInt("last_seen_release", Int.MAX_VALUE).commit()
        val video = File(context.cacheDir, "player-reconnection.mp4")
        video.writeBytes(Base64.decode(instrumentation.context.assets.open("native-pip/portrait.mp4.base64").use { it.readBytes() }, Base64.DEFAULT))
        val nextVideo = File(context.cacheDir, "player-reconnection-next.mp4")
        video.copyTo(nextVideo, overwrite = true)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW))
        try {
            start(scenario, video, "Before dismissal")
            waitFor(scenario, "initial playback") { activity ->
                val player = PlayerHolder.getInstance().player.orElse(null)
                player?.getExoPlayer()?.playbackState == Media3Player.STATE_READY &&
                    title(activity) == "Before dismissal"
            }
            lateinit var retained: VideoDetailFragment
            onActivity(scenario) { activity ->
                retained = detail(activity)!!
                PlayerHolder.getInstance().player.get().exoPlayer.pause()
                sheet(activity).state = BottomSheetBehavior.STATE_COLLAPSED
            }
            waitFor(scenario, "collapsed miniplayer") { sheet(it).state == BottomSheetBehavior.STATE_COLLAPSED }
            onActivity(scenario) { activity ->
                assertTrue(detail(activity)!!.requireView().findViewById<View>(R.id.overlay_close_button).performClick())
            }
            waitFor(scenario, "dismissed playback") { activity ->
                PlayerHolder.getInstance().player.isEmpty && sheet(activity).state == BottomSheetBehavior.STATE_HIDDEN
            }

            // Start directly through the service, as Radio and list-item playback do. Opening a
            // new detail page first would reset dismissal and conceal this regression.
            val nextItem = localItem(nextVideo, "After dismissal")
            onActivity(scenario) { activity ->
                val intent = NavigationHelper.getPlayerIntent(activity, PlayerService::class.java, LocalMediaPlayQueue(listOf(nextItem), 0), PlayerIntentType.AllOthers)
                    .putExtra(Player.PLAY_WHEN_READY, true)
                    .putExtra(Player.RESUME_PLAYBACK, false)
                ContextCompat.startForegroundService(activity, intent)
            }
            waitFor(scenario, "new playback service") {
                val player = PlayerHolder.getInstance().player.orElse(null)
                player?.getExoPlayer() != null && player.playQueue?.item?.url == nextItem.url
            }
            onActivity(scenario) {
                // Keep the short fixture playing while the sheet settles and controls are checked.
                PlayerHolder.getInstance().player.get().exoPlayer.repeatMode = Media3Player.REPEAT_MODE_ONE
            }
            waitFor(scenario, "new playback and metadata on the retained detail") { activity ->
                val player = PlayerHolder.getInstance().player.orElse(null)
                player?.getExoPlayer()?.playbackState == Media3Player.STATE_READY &&
                    title(activity) == "After dismissal" &&
                    sheet(activity).state == BottomSheetBehavior.STATE_COLLAPSED
            }
            onActivity(scenario) { activity ->
                assertSame(retained, detail(activity))
                val player = PlayerHolder.getInstance().player.get()
                assertEquals("After dismissal", player.playQueue!!.item!!.title)
                assertEquals(nextItem.url, player.playQueue!!.item!!.url)
                assertTrue(player.playWhenReady)
                val pause = retained.requireView().findViewById<View>(R.id.overlay_play_pause_button)
                assertTrue(pause.performClick())
            }
            waitFor(scenario, "miniplayer pause control") { !PlayerHolder.getInstance().player.get().playWhenReady }
            onActivity(scenario) {
                assertTrue(retained.requireView().findViewById<View>(R.id.overlay_play_pause_button).performClick())
            }
            waitFor(scenario, "miniplayer resume control") { PlayerHolder.getInstance().player.get().isPlaying }
        } finally {
            onActivity(scenario) { PlayerHolder.getInstance().stopService() }
            scenario.close()
            prefs.edit().apply {
                previousFullscreen?.let { putBoolean(fullscreenKey, it) } ?: remove(fullscreenKey)
                previousAutoplay?.let { putString(autoplayKey, it) } ?: remove(autoplayKey)
                previousStarPrompt?.let { putBoolean(starPromptKey, it) } ?: remove(starPromptKey)
            }.commit()
            changelog.edit().apply {
                previousSeenRelease?.let { putInt("last_seen_release", it) } ?: remove("last_seen_release")
            }.commit()
            video.delete()
            nextVideo.delete()
        }
    }

    private fun start(scenario: ActivityScenario<MainActivity>, file: File, title: String) {
        onActivity(scenario) { activity ->
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            val item = localItem(file, title)
            NavigationHelper.playOnMainPlayer(activity, LocalMediaPlayQueue(listOf(item), 0))
        }
    }

    private fun localItem(file: File, title: String) = PlayQueueItem.localMedia(title, file.toURI().toString(), 8, "", "", "", "video/mp4", -1, true, null)

    private fun detail(activity: MainActivity) = activity.supportFragmentManager.findFragmentById(R.id.fragment_player_holder) as? VideoDetailFragment

    private fun title(activity: MainActivity) = detail(activity)?.view?.findViewById<TextView>(R.id.overlay_title_text_view)?.text?.toString()

    private fun sheet(activity: MainActivity) = BottomSheetBehavior.from(activity.findViewById<View>(R.id.fragment_player_holder))

    private fun waitFor(scenario: ActivityScenario<MainActivity>, description: String, condition: (MainActivity) -> Boolean) {
        repeat(200) {
            var ready = false
            onActivity(scenario) { ready = condition(it) }
            if (ready) return
            Thread.sleep(50)
        }
        var actual = ""
        onActivity(scenario) { activity ->
            val player = PlayerHolder.getInstance().player.orElse(null)
            val engine = player?.getExoPlayer()
            actual = "queue=${player?.playQueue?.item?.url}, title=${title(activity)}, " +
                "state=${engine?.playbackState}, playWhenReady=${engine?.playWhenReady}, " +
                "error=${engine?.playerError}, sheet=${sheet(activity).state}"
        }
        throw AssertionError("Timed out waiting for $description: $actual")
    }

    private fun onActivity(scenario: ActivityScenario<MainActivity>, action: (MainActivity) -> Unit) {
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
        assertTrue("Main-thread action timed out", done.await(10, TimeUnit.SECONDS))
        failure.get()?.let { throw it }
    }
}
