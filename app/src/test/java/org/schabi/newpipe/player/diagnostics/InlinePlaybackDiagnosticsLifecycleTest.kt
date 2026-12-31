/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.diagnostics

import android.app.Application
import android.os.Looper
import android.view.Display
import android.view.View
import android.widget.FrameLayout
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player as Media3Player
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.google.android.material.bottomsheet.BottomSheetBehavior
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.MockedStatic
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.junit.rules.TimeoutRule
import org.robolectric.shadows.ShadowChoreographer
import org.schabi.newpipe.R
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.ui.MainPlayerUi
import org.schabi.newpipe.player.ui.PlayerUiList
import org.schabi.newpipe.profiles.ProfileManager

/** Runs the actual sampler and lifecycle callbacks with deterministic decoder/worker timing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class InlinePlaybackDiagnosticsLifecycleTest {
    @get:Rule
    val timeout = TimeoutRule(60, TimeUnit.SECONDS)

    private val context get() = RuntimeEnvironment.getApplication()
    private val owner = ViewOwner()
    private val player = mock(Player::class.java)
    private var engine = mock(ExoPlayer::class.java)
    private var counters = DecoderCounters()
    private var currentItem = item("first")
    private var profile = "first-profile"
    private val workers = mutableListOf<Worker>()
    private lateinit var profiles: MockedStatic<ProfileManager>
    private lateinit var executors: MockedStatic<Executors>
    private lateinit var choreographerFrameDelay: Duration
    private var choreographerWasPaused = false

    @Before
    fun setUp() {
        choreographerFrameDelay = ShadowChoreographer.getFrameDelay()
        choreographerWasPaused = ShadowChoreographer.isPaused()
        // PAUSED loopers still auto-advance vsync unless the frame scheduler is paused too.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        assertTrue(InlinePlaybackDiagnostics.isAvailable())
        InlinePlaybackDiagnostics.clear()
        profiles = mockStatic(ProfileManager::class.java)
        profiles.`when`<String> { ProfileManager.getActiveProfileId(context) }.thenAnswer { profile }
        executors = mockStatic(Executors::class.java) { invocation ->
            if (invocation.method.name == "newSingleThreadScheduledExecutor" && invocation.arguments.size == 1) {
                val executor = mock(ScheduledExecutorService::class.java)
                doAnswer { scheduled ->
                    workers += Worker(executor, scheduled.getArgument(0))
                    null
                }.`when`(executor).scheduleAtFixedRate(any(Runnable::class.java), anyLong(), anyLong(), any(TimeUnit::class.java))
                executor
            } else {
                invocation.callRealMethod()
            }
        }

        `when`(player.getExoPlayer()).thenAnswer { engine }
        `when`(player.currentItem).thenAnswer { currentItem }
        `when`(player.videoPlayerSelected()).thenReturn(true)
        `when`(player.UIs()).thenReturn(PlayerUiList(mock(MainPlayerUi::class.java)))
        prepareEngine(engine, counters)
        val root = mock(View::class.java)
        `when`(root.context).thenReturn(context)
        `when`(root.rootView).thenReturn(root)
        `when`(root.isAttachedToWindow).thenReturn(true)
        `when`(root.isShown).thenReturn(true)
        val display = mock(Display::class.java)
        `when`(display.refreshRate).thenReturn(60f)
        `when`(root.display).thenReturn(display)
        val holder = FrameLayout(context).apply {
            layoutParams = CoordinatorLayout.LayoutParams(100, 100).apply {
                behavior = BottomSheetBehavior<FrameLayout>().apply { state = BottomSheetBehavior.STATE_EXPANDED }
            }
        }
        `when`(root.findViewById<View>(R.id.fragment_player_holder)).thenReturn(holder)
        val fragment = mock(Fragment::class.java)
        `when`(fragment.viewLifecycleOwner).thenReturn(owner)
        InlinePlaybackDiagnostics.observe(fragment, root, { player }, { true })
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
    }

    @After
    fun tearDown() {
        try {
            InlinePlaybackDiagnostics.clear()
            if (owner.lifecycle.currentState != Lifecycle.State.DESTROYED) {
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            }
        } finally {
            if (this::executors.isInitialized) executors.close()
            if (this::profiles.isInitialized) profiles.close()
            if (this::choreographerFrameDelay.isInitialized) {
                ShadowChoreographer.setFrameDelay(choreographerFrameDelay)
                ShadowChoreographer.setPaused(choreographerWasPaused)
            }
        }
    }

    @Test
    fun optInRequiresAdvancingFramesForTheSameEngineAndItem() {
        counters.renderedOutputBufferCount = 10
        advance(250)
        assertNull(InlinePlaybackDiagnostics.report())
        assertTrue(workers.isEmpty())

        arm()
        advance(250)
        assertEquals("armed", state())
        currentItem = item("next")
        counters.renderedOutputBufferCount++
        advance(250)
        assertEquals("armed", state())

        val previousEngine = engine
        engine = mock(ExoPlayer::class.java)
        counters = DecoderCounters().apply { renderedOutputBufferCount = 50 }
        prepareEngine(engine, counters)
        advance(250)
        assertEquals("armed", state())
        counters.renderedOutputBufferCount++
        advance(250)

        assertEquals("capturing", state())
        val sample = report().getJSONArray("playback").getJSONObject(0)
        assertEquals(51, sample.getInt("renderedVideoFrames"))
        assertEquals(1.5, sample.getDouble("speed"), 0.0)
        verify(previousEngine, never()).addAnalyticsListener(any(AnalyticsListener::class.java))
        verify(engine).addAnalyticsListener(any(AnalyticsListener::class.java))
        assertEquals(1, workers.size)
    }

    @Test
    fun pausingEndsCaptureAndResumeDoesNotRestartItWithoutAnotherOptIn() {
        beginCapture()
        owner.lifecycle.currentState = Lifecycle.State.STARTED

        assertEquals("view_left", state())
        verify(engine).removeAnalyticsListener(any(AnalyticsListener::class.java))
        verify(workers.single().executor).shutdownNow()
        val ended = InlinePlaybackDiagnostics.report()
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        counters.renderedOutputBufferCount++
        advance(1_000)

        assertEquals(ended, InlinePlaybackDiagnostics.report())
        verify(engine, times(1)).addAnalyticsListener(any(AnalyticsListener::class.java))
        assertEquals(1, workers.size)
    }

    @Test
    fun destroyingAnArmedViewRemovesItsPendingProbe() {
        arm()
        owner.lifecycle.currentState = Lifecycle.State.DESTROYED
        clearInvocations(player)
        counters.renderedOutputBufferCount++
        advance(1_000)

        verify(player, never()).getExoPlayer()
        assertTrue(workers.isEmpty())
        assertEquals("armed", state())
    }

    @Test
    fun profileChangeWhileArmedRemainsTheReasonAfterTheArmDeadline() {
        arm()
        profile = "another-profile"
        advance(250)
        assertEquals("profile_changed", state())
        clearInvocations(player)
        advance(120_000)

        assertEquals("profile_changed", state())
        verify(player, never()).getExoPlayer()
        assertTrue(workers.isEmpty())
    }

    @Test
    fun armExpiresWithoutDecodedProgressAndLateFramesCannotStartIt() {
        arm()
        advance(120_000)
        assertEquals("expired", state())
        clearInvocations(player)
        counters.renderedOutputBufferCount++
        advance(1_000)

        assertEquals("expired", state())
        verify(player, never()).getExoPlayer()
        assertTrue(workers.isEmpty())
    }

    @Test
    fun clearAndRearmNeedFreshProgressAndIgnoreTheOldWorkersDelayedCompletion() {
        beginCapture()
        val oldWorker = workers.single()
        InlinePlaybackDiagnostics.clear()
        assertNull(InlinePlaybackDiagnostics.report())
        verify(oldWorker.executor).shutdownNow()
        advance(31_000)

        counters.renderedOutputBufferCount++
        arm()
        assertEquals("armed", state())
        counters.renderedOutputBufferCount++
        advance(250)
        assertEquals("capturing", state())
        val newWorker = workers.last()
        assertEquals(2, workers.size)

        // A task already running when shutdownNow was called can still post its completion.
        oldWorker.tick.run()
        newWorker.tick.run()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("capturing", state())
        val seconds = report().getJSONArray("uiSeconds")
        assertEquals(1, (0 until seconds.length()).sumOf { seconds.getJSONObject(it).getInt("mainResponses") })
        verify(newWorker.executor, never()).shutdownNow()
        assertFalse(report().toString().contains("fixture.invalid"))
    }

    private fun arm() {
        assertTrue(InlinePlaybackDiagnostics.startCapture(context))
    }

    private fun beginCapture() {
        counters.renderedOutputBufferCount = 10
        arm()
        assertEquals("armed", state())
        counters.renderedOutputBufferCount++
        advance(250)
        assertEquals("capturing", state())
    }

    private fun prepareEngine(value: ExoPlayer, decoded: DecoderCounters) {
        `when`(value.videoDecoderCounters).thenReturn(decoded)
        `when`(value.playbackParameters).thenReturn(PlaybackParameters(1.5f))
        `when`(value.isPlaying).thenReturn(true)
        `when`(value.playWhenReady).thenReturn(true)
        `when`(value.playbackState).thenReturn(Media3Player.STATE_READY)
    }

    private fun advance(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
    private fun report() = JSONObject(requireNotNull(InlinePlaybackDiagnostics.report()))
    private fun state() = report().getString("state")

    private class ViewOwner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    private data class Worker(val executor: ScheduledExecutorService, val tick: Runnable)

    private companion object {
        fun item(id: String): PlayQueueItem = mock(PlayQueueItem::class.java).also {
            `when`(it.serviceId).thenReturn(0)
            `when`(it.url).thenReturn("https://fixture.invalid/$id")
        }
    }
}
