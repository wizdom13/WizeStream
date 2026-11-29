/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.voiceover

import android.app.Application
import android.os.Looper
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyFloat
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VoiceOverPlaybackControllerTest {
    @Test
    fun actualMedia3EventsDrivePlaybackAndRebindingRejectsOldEngineCallbacks() {
        val original = FakeEngine(position = 2000)
        val voice = FakeEngine(state = Player.STATE_IDLE)
        val gains = mutableListOf<Float>()
        val controller = VoiceOverPlaybackController({ voice.player }, {}, gains::add)
        try {
            controller.attach(original.player)
            controller.start("https://voice.example/translation.mp3")
            voice.state = Player.STATE_READY
            voice.emit(Player.EVENT_PLAYBACK_STATE_CHANGED)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(VoiceOverPlaybackState.PAUSED, controller.state)
            assertFalse(voice.playIntent)
            original.playIntent = true
            original.emit(Player.EVENT_IS_PLAYING_CHANGED)
            assertEquals(VoiceOverPlaybackState.PLAYING, controller.state)
            assertTrue(voice.playIntent)
            assertEquals(0.15f, gains.last(), 0f)

            original.position = 11_000
            original.emit(Player.EVENT_POSITION_DISCONTINUITY)
            assertEquals(11_000L, voice.position)
            original.rate = PlaybackParameters(1.5f, 0.8f)
            original.emit(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)
            assertEquals(original.rate, voice.rate)

            val staleListener = original.listeners.single()
            controller.attach(null)
            assertFalse(voice.playIntent)
            assertEquals(1f, gains.last(), 0f)
            val replacement = FakeEngine(position = 7000)
            controller.attach(replacement.player)
            assertEquals(VoiceOverPlaybackState.PAUSED, controller.state)
            assertEquals(7000L, voice.position)
            assertTrue(original.listeners.isEmpty())
            original.position = 59_000
            staleListener.onEvents(original.player, events(Player.EVENT_POSITION_DISCONTINUITY))
            assertEquals("The released engine must not reposition the retained companion", 7000L, voice.position)
            assertEquals(1, voice.preparations)
            verify(original.player, never()).setVolume(anyFloat())
            verify(original.player, never()).play()
            verify(original.player, never()).pause()
            verify(original.player, never()).seekTo(anyLong())
            verify(original.player, never()).release()
        } finally {
            controller.release()
        }
        assertEquals(1, voice.releases)
        assertTrue(voice.listeners.isEmpty())
    }

    @Test
    fun stoppedSessionCannotBeRevivedByAPostedReadyCallback() {
        val primary = FakeEngine(playIntent = true)
        val voice = FakeEngine(state = Player.STATE_IDLE)
        val controller = VoiceOverPlaybackController({ voice.player }, {}, {})
        controller.attach(primary.player)
        controller.start("https://voice.example/translation.mp3")
        voice.state = Player.STATE_READY
        voice.emit(Player.EVENT_PLAYBACK_STATE_CHANGED)
        controller.stop()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(VoiceOverPlaybackState.IDLE, controller.state)
        assertEquals(1f, controller.originalGain, 0f)
        assertFalse(controller.isActive)
        assertFalse(voice.playIntent)
        assertEquals(1, voice.releases)
        controller.release()
    }

    @Test
    fun completedAudioMustBeHttpsWithoutEmbeddedCredentials() {
        var creations = 0
        val controller = VoiceOverPlaybackController(
            {
                creations++
                error("Invalid URLs must never create a network player")
            },
            {},
            {}
        )
        try {
            for (url in listOf("http://voice.example/a.mp3", "file:///private/a.mp3", "https://user:token@voice.example/a.mp3", "not a URL", "https:///a.mp3")) {
                controller.start(url)
                assertEquals(VoiceOverPlaybackState.FAILED, controller.state)
                assertFalse(controller.isActive)
                assertEquals(1f, controller.originalGain, 0f)
            }
            assertEquals(0, creations)
            assertTrue(VoiceOverPlaybackController.isHttpsAudioUrl("https://voice.example/a.mp3?signature=opaque"))
        } finally {
            controller.release()
        }
    }

    private class FakeEngine(
        var position: Long = 1000,
        var state: Int = Player.STATE_READY,
        var playIntent: Boolean = false
    ) {
        val player = mock(ExoPlayer::class.java)
        val listeners = mutableListOf<Player.Listener>()
        var rate = PlaybackParameters.DEFAULT
        var gain = 1f
        var preparations = 0
        var releases = 0

        init {
            `when`(player.applicationLooper).thenReturn(Looper.getMainLooper())
            `when`(player.currentPosition).thenAnswer { position }
            `when`(player.contentPosition).thenAnswer { position }
            `when`(player.duration).thenReturn(60_000L)
            `when`(player.playbackState).thenAnswer { state }
            `when`(player.playWhenReady).thenAnswer { playIntent }
            `when`(player.isPlaying).thenAnswer { playIntent && state == Player.STATE_READY }
            `when`(player.playbackParameters).thenAnswer { rate }
            `when`(player.volume).thenAnswer { gain }
            doAnswer {
                listeners += it.getArgument<Player.Listener>(0)
                null
            }.`when`(player).addListener(any(Player.Listener::class.java))
            doAnswer {
                listeners -= it.getArgument<Player.Listener>(0)
                null
            }.`when`(player).removeListener(any(Player.Listener::class.java))
            doAnswer {
                position = it.getArgument(0)
                null
            }.`when`(player).seekTo(anyLong())
            doAnswer {
                playIntent = it.getArgument(0)
                null
            }.`when`(player).setPlayWhenReady(org.mockito.ArgumentMatchers.anyBoolean())
            doAnswer {
                rate = it.getArgument(0)
                null
            }.`when`(player).setPlaybackParameters(any(PlaybackParameters::class.java))
            doAnswer {
                gain = it.getArgument(0)
                null
            }.`when`(player).setVolume(anyFloat())
            doAnswer {
                position = it.getArgument(1)
                null
            }.`when`(player).setMediaItem(any(MediaItem::class.java), anyLong())
            doAnswer {
                preparations++
                state = Player.STATE_BUFFERING
                null
            }.`when`(player).prepare()
            doAnswer {
                releases++
                null
            }.`when`(player).release()
        }

        fun emit(event: Int) {
            listeners.toList().forEach { it.onEvents(player, events(event)) }
        }
    }

    private companion object {
        fun events(event: Int) = Player.Events(FlagSet.Builder().add(event).build())
    }
}
