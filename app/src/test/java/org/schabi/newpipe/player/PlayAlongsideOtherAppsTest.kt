// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player

import android.app.Application
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import androidx.media3.common.Player as Media3Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.preference.PreferenceManager
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.player.helper.AudioReactor
import org.schabi.newpipe.player.notification.PlaybackNotificationPublication
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.ui.PlayerUiList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 35], application = Application::class)
class PlayAlongsideOtherAppsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val manager get() = shadowOf(context.getSystemService(AudioManager::class.java))
    private val engine = mock(ExoPlayer::class.java)
    private val player = mock(Player::class.java)
    private lateinit var audio: PlayerAudioController

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
        `when`(player.context).thenReturn(context)
        `when`(player.prefs).thenReturn(prefs)
        `when`(player.exoPlayer).thenReturn(engine)
        `when`(player.getExoPlayer()).thenReturn(engine)
        `when`(engine.playWhenReady).thenReturn(true)
        `when`(engine.playbackState).thenReturn(Media3Player.STATE_READY)
        `when`(player.playWhenReady).thenAnswer { engine.playWhenReady }
        audio = PlayerAudioController(player)
        `when`(player.outputMuted).thenAnswer { audio.outputMuted }
    }

    private fun attach(): AudioReactor {
        audio.attachAudioSession(0)
        val reactor = AudioReactor(context, engine, audio.volume::setFocusMultiplier)
        `when`(player.audioReactor).thenReturn(reactor)
        return reactor
    }

    private fun alongside(enabled: Boolean) {
        prefs.edit().putBoolean(context.getString(R.string.play_alongside_other_apps_key), enabled).commit()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun switchingDuringFocusRecoveryRestoresOnlyTheFocusMultiplierAndRetiresOldCallbacks() {
        prefs.edit().putBoolean(context.getString(R.string.resume_on_audio_focus_gain_key), true).commit()
        val reactor = attach()
        reactor.requestAudioFocus()
        val previous = manager.lastAudioFocusRequest.listener
        previous.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(0.2f, audio.volume.effectiveVolume(false, 1f, 1f), 0f)
        previous.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        verify(engine).play()

        alongside(true)
        assertSame(previous, manager.lastAbandonedAudioFocusListener)
        previous.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        previous.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals(0.4f, audio.volume.effectiveVolume(false, 0.5f, 0.8f), 0f)
        assertEquals(0f, audio.volume.effectiveVolume(true, 1f, 1f), 0f)

        alongside(false)
        val current = manager.lastAudioFocusRequest.listener
        assertNotSame(previous, current)
        previous.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        verify(engine, never()).pause()
        verify(engine).play()
        current.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        verify(engine).pause()
    }

    @Test
    fun savedOptInSurvivesPlayerChangesManualPlayAndMuteCycles() {
        alongside(true)
        `when`(player.playQueue).thenReturn(mock(PlayQueue::class.java))
        val transport = PlayerTransportController(player, mock(SleepTimerPlaybackController::class.java))
        for (type in PlayerType.entries) {
            `when`(player.playerType).thenReturn(type)
            val reactor = attach()
            transport.play()
            AppPlaybackMute.toggle(prefs)
            AppPlaybackMute.toggle(prefs)
            assertNull(manager.lastAudioFocusRequest)
            transport.pause()
            audio.releaseAudioSession()
            reactor.dispose()
        }
        alongside(false)
        assertNull(manager.lastAudioFocusRequest)
    }

    @Test
    fun returningToNormalDoesNotTakeFocusWhilePausedMutedOrFinished() {
        alongside(true)
        attach()
        `when`(engine.playWhenReady).thenReturn(false)
        alongside(false)
        assertNull(manager.lastAudioFocusRequest)
        alongside(true)
        `when`(engine.playWhenReady).thenReturn(true)
        `when`(engine.playbackState).thenReturn(Media3Player.STATE_ENDED)
        alongside(false)
        assertNull(manager.lastAudioFocusRequest)
        alongside(true)
        `when`(engine.playbackState).thenReturn(Media3Player.STATE_BUFFERING)
        AppPlaybackMute.toggle(prefs)
        alongside(false)
        assertNull(manager.lastAudioFocusRequest)
        AppPlaybackMute.toggle(prefs)
        assertEquals(AudioManager.AUDIOFOCUS_GAIN, manager.lastAudioFocusRequest.durationHint)
        verify(engine, never()).play()
    }

    @Test
    fun disconnectingHeadphonesStillPausesPlayback() {
        alongside(true)
        attach()
        `when`(player.notificationPublication).thenReturn(PlaybackNotificationPublication())
        `when`(player.UIs()).thenReturn(PlayerUiList())
        val broadcasts = PlayerBroadcastController(player)
        broadcasts.register()
        try {
            context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            shadowOf(Looper.getMainLooper()).idle()
            verify(player).pause()
        } finally {
            broadcasts.unregister()
        }
    }
}
