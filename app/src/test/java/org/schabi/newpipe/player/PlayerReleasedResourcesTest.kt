/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player

import android.app.Application
import androidx.media3.exoplayer.ExoPlayer
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.schabi.newpipe.player.helper.AudioReactor
import org.schabi.newpipe.player.playback.MediaSourceManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PlayerReleasedResourcesTest {
    @Test
    fun retiredAudioReactorDoesNotKeepTheReleasedPlayerReachable() {
        val player = mock(Player::class.java, CALLS_REAL_METHODS)
        val reactor = mock(AudioReactor::class.java)
        player.setAudioReactorForLifecycle(reactor)
        assertSame(reactor, player.audioReactor)
        doAnswer {
            assertNull(player.audioReactor)
            null
        }.`when`(reactor).dispose()

        player.disposeAudioReactorForLifecycle()
        player.disposeAudioReactorForLifecycle()

        assertNull(player.audioReactor)
        verify(reactor, times(1)).dispose()
    }

    @Test
    fun disposedManagerIsNotRetainedAndIsNotDisposedAgain() {
        val controller = mock(PlayerLifecycleController::class.java, CALLS_REAL_METHODS)
        val manager = mock(MediaSourceManager::class.java)
        ReflectionHelpers.setField(controller, "playQueueManager", manager)
        doAnswer {
            assertNull(ReflectionHelpers.getField<MediaSourceManager?>(controller, "playQueueManager"))
            null
        }.`when`(manager).dispose()

        controller.disposePlayQueueManager()
        controller.disposePlayQueueManager()

        assertNull(ReflectionHelpers.getField<MediaSourceManager?>(controller, "playQueueManager"))
        verify(manager, times(1)).dispose()
    }

    @Test
    fun retireFocusBeforeStoppingAndReleaseEvenIfStopThrows() {
        val engine = mock(ExoPlayer::class.java)
        val reactor = mock(AudioReactor::class.java)
        val failure = IllegalStateException("stop failed")
        doThrow(failure).`when`(engine).stop()

        try {
            releasePlaybackEngine(engine, reactor::dispose)
            fail("Expected stop failure")
        } catch (error: IllegalStateException) {
            assertSame(failure, error)
        }

        inOrder(reactor, engine).apply {
            verify(reactor).dispose()
            verify(engine).stop()
            verify(engine).release()
        }
    }

    @Test
    fun failureToRetireFocusStillReleasesEngine() {
        val engine = mock(ExoPlayer::class.java)
        val failure = IllegalStateException("focus teardown failed")
        try {
            releasePlaybackEngine(engine) { throw failure }
            fail("Expected focus failure")
        } catch (error: IllegalStateException) {
            assertSame(failure, error)
        }
        inOrder(engine).apply {
            verify(engine).stop()
            verify(engine).release()
        }
    }
}
