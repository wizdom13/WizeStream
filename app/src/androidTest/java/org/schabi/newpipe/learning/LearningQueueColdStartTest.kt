/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.learning

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import android.util.Base64
import androidx.core.content.ContextCompat
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player as Media3Player
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.PlayerIntentType
import org.schabi.newpipe.player.PlayerService
import org.schabi.newpipe.player.mediasession.MediaSessionStopDiagnostics
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper

/** Exercises the real service, serialized queue handoff and Media3 engine without network fixtures. */
class LearningQueueColdStartTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test(timeout = 90_000)
    fun laterLessonStartsInFreshPlayerAndNextLessonStillWorks() {
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val directory = File(context.cacheDir, "learning-start-" + UUID.randomUUID()).apply { check(mkdir()) }
        val connected = CountDownLatch(1)
        var service: PlayerService? = null
        var bound = false
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                service = (binder as PlayerService.LocalBinder).service
                connected.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        try {
            MediaSessionStopDiagnostics.clear()
            val bytes = Base64.decode(
                instrumentation.context.assets.open("native-pip/portrait.mp4.base64").use { it.readBytes() },
                Base64.DEFAULT
            )
            val files = (1..3).map { index -> File(directory, "lesson-$index.mp4").apply { writeBytes(bytes) } }
            val profile = ProfileManager.getActiveProfileId(context)
            val course = LearningPlaylistContext("cold-start-course", "Course", profile)
            ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
                scenario.onActivity {
                    bound = context.bindService(
                        Intent(context, PlayerService::class.java).setAction(PlayerService.BIND_PLAYER_HOLDER_ACTION),
                        connection,
                        Context.BIND_AUTO_CREATE
                    )
                }
                assertTrue(bound)
                assertTrue(connected.await(10, TimeUnit.SECONDS))
                instrumentation.runOnMainSync { service!!.destroyPlayerAndStopService() }
                for (resume in listOf(1_250L, PlayQueueItem.RECOVERY_UNSET)) {
                    scenario.onActivity {
                        assertNull(service!!.player)
                        MediaSessionStopDiagnostics.clearStop()
                        val queue = LocalMediaPlayQueue(
                            files.mapIndexed { index, file ->
                                PlayQueueItem.localMedia("Lesson ${index + 1}", file.toURI().toString(), 8, null, null, null, "video/mp4", -1, true, null)
                            },
                            1
                        ).apply {
                            learningPlaylistContext = course
                            if (resume != PlayQueueItem.RECOVERY_UNSET) setRecovery(index, resume)
                        }
                        val intent = NavigationHelper.getPlayerIntent(context, PlayerService::class.java, queue, PlayerIntentType.AllOthers)
                            .putExtra(Player.PLAY_WHEN_READY, false)
                            .putExtra(Player.RESUME_PLAYBACK, false)
                        ContextCompat.startForegroundService(context, intent)
                    }
                    waitFor("selected second lesson", {
                        playbackDiagnostic(service?.player, 1, files[1].toURI().toString(), resume)
                    }) {
                        val player = service?.player ?: return@waitFor false
                        val engine = player.getExoPlayer() ?: return@waitFor false
                        player.playQueue?.index == 1 && player.currentItem?.url == files[1].toURI().toString() &&
                            engine.currentMediaItemIndex == 1 && engine.playbackState == Media3Player.STATE_READY &&
                            player.currentMetadata?.streamUrl == files[1].toURI().toString() &&
                            (resume == PlayQueueItem.RECOVERY_UNSET || engine.currentPosition == resume)
                    }
                    val transitions = ArrayDeque<String>()
                    fun recordTransition(label: String, engine: Media3Player) {
                        if (transitions.size == 48) transitions.removeFirst()
                        val player = service?.player
                        transitions.addLast(
                            "$label: index=${engine.currentMediaItemIndex}, state=${engine.playbackState}, " +
                                "play=${engine.playWhenReady}, error=${engine.playerError?.errorCode}, " +
                                "queue=${player?.playQueue?.index}, pending=${player?.learningQueueStart?.isPending}, " +
                                "app=${player?.currentState}, retired=${player?.learningQueueStart?.lastRetirement}"
                        )
                    }

                    var observedEngine: Media3Player? = null
                    val observer = object : Media3Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            observedEngine?.let { recordTransition("state=$playbackState", it) }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            observedEngine?.let { recordTransition("error=${error.errorCode}", it) }
                        }

                        override fun onEvents(player: Media3Player, events: Media3Player.Events) {
                            val ids = (0 until events.size()).joinToString(",") { events.get(it).toString() }
                            recordTransition("events=$ids", player)
                        }
                    }
                    try {
                        instrumentation.runOnMainSync {
                            val player = service!!.player!!
                            val queue = player.playQueue!!
                            assertEquals(course, queue.learningPlaylistContext)
                            assertSame(queue.item, player.currentItem)
                            assertFalse(player.exoPlayer.playWhenReady)
                            val engine = player.exoPlayer
                            observedEngine = engine
                            engine.addListener(observer)
                            recordTransition("before selection", engine)
                            player.selectQueueItem(checkNotNull(queue.getItem(2)))
                            recordTransition("after selection", engine)
                        }
                        waitFor("next lesson", {
                            playbackDiagnostic(service?.player, 2, files[2].toURI().toString(), PlayQueueItem.RECOVERY_UNSET) +
                                ", transitions=${transitions.joinToString(" | ")}"
                        }) {
                            val player = service?.player ?: return@waitFor false
                            val engine = player.getExoPlayer() ?: return@waitFor false
                            player.playQueue?.index == 2 && player.currentItem?.url == files[2].toURI().toString() &&
                                engine.currentMediaItemIndex == 2 && engine.playbackState == Media3Player.STATE_READY
                        }
                    } finally {
                        instrumentation.runOnMainSync { observedEngine?.removeListener(observer) }
                    }
                    instrumentation.runOnMainSync { service!!.destroyPlayerAndStopService() }
                }
            }
        } finally {
            instrumentation.runOnMainSync {
                service?.destroyPlayerAndStopService()
                if (bound) context.unbindService(connection)
                MediaSessionStopDiagnostics.clear()
            }
            directory.deleteRecursively()
        }
    }

    private fun playbackDiagnostic(player: Player?, expectedIndex: Int, expectedUrl: String, resume: Long): String {
        val engine = player?.getExoPlayer()
        val selected = player?.playQueue?.item
        val owner = player?.activeManagedSource()
        val window = engine?.currentTimeline?.takeUnless { it.isEmpty }?.let { timeline ->
            engine.currentMediaItemIndex.takeIf { it in 0 until timeline.windowCount }?.let {
                timeline.getWindow(it, androidx.media3.common.Timeline.Window())
            }
        }
        return "expectedIndex=$expectedIndex, expectedRecovery=$resume, playerPresent=${player != null}, " +
            "queueIndex=${player?.playQueue?.index}, itemMatches=${player?.currentItem?.url == expectedUrl}, " +
            "metadataMatches=${player?.currentMetadata?.streamUrl == expectedUrl}, " +
            "engineIndex=${engine?.currentMediaItemIndex}, engineState=${engine?.playbackState}, " +
            "position=${engine?.currentPosition}, mediaItemCount=${engine?.mediaItemCount}, " +
            "playWhenReady=${engine?.playWhenReady}, errorCode=${engine?.playerError?.errorCode}, " +
            "managedSourcePresent=${owner != null}, managedSourceMatches=${selected != null && owner?.isStreamEqual(selected) == true}, " +
            "windowPlaceholder=${window?.isPlaceholder}, appState=${player?.currentState}, " +
            "pendingSelection=${player?.learningQueueStart?.isPending}, " +
            "selectionRetirement=${player?.learningQueueStart?.lastRetirement}, " +
            "sessionStop=${MediaSessionStopDiagnostics.lastStop}"
    }

    private fun waitFor(label: String, diagnostic: () -> String, condition: () -> Boolean) {
        repeat(300) {
            var reached = false
            instrumentation.runOnMainSync { reached = condition() }
            if (reached) return
            Thread.sleep(50)
        }
        var finalState = ""
        instrumentation.runOnMainSync { finalState = diagnostic() }
        throw AssertionError("Learning playback did not reach $label: $finalState")
    }
}
