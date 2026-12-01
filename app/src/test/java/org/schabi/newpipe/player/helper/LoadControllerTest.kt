/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.helper

import android.app.Application
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class LoadControllerTest {
    @Test
    fun realExoPlayerBuildsAndPreparesWithConfiguredBackBufferAccessors() {
        val delegate = DefaultLoadControl.Builder().setBackBuffer(2_000, true).build()
        val control = LoadController(delegate)
        // ExoPlayer's constructor calls both modern accessors before onPrepared. An omitted Java
        // default forward throws here even when direct shouldContinueLoading tests pass.
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).setLoadControl(control).build()
        try {
            assertEquals(2_000_000L, control.getBackBufferDurationUs(PlayerId.UNSET))
            assertTrue(control.retainBackBufferFromKeyframe(PlayerId.UNSET))
            player.prepare()
            assertEquals(Player.STATE_ENDED, player.playbackState)
            assertFalse(player.playWhenReady)
        } finally {
            player.release()
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(player.playerError)
    }

    @Test
    fun pauseAndLifecycleResetApplyToTheModernMedia3Callbacks() {
        var prepared = 0
        var stopped = 0
        var released = 0
        val delegate = object : DefaultLoadControl() {
            override fun onPrepared(playerId: PlayerId) {
                prepared++
            }
            override fun onStopped(playerId: PlayerId) {
                stopped++
            }
            override fun onReleased(playerId: PlayerId) {
                released++
            }
            override fun shouldContinueLoading(parameters: LoadControl.Parameters) = true
        }
        val control = LoadController(delegate)
        val parameters = LoadControl.Parameters(PlayerId.UNSET, Timeline.EMPTY, LoadControl.EMPTY_MEDIA_PERIOD_ID, 0, 0, 1f, true, false, C.TIME_UNSET, C.TIME_UNSET)
        assertTrue(control.shouldContinueLoading(parameters))
        control.disablePreloadingOfCurrentTrack()
        assertFalse(control.shouldContinueLoading(parameters))
        control.onPrepared(PlayerId.UNSET)
        assertTrue(control.shouldContinueLoading(parameters))
        control.disablePreloadingOfCurrentTrack()
        control.onStopped(PlayerId.UNSET)
        assertTrue(control.shouldContinueLoading(parameters))
        control.disablePreloadingOfCurrentTrack()
        control.onReleased(PlayerId.UNSET)
        assertTrue(control.shouldContinueLoading(parameters))
        assertEquals(listOf(1, 1, 1), listOf(prepared, stopped, released))
    }
}
