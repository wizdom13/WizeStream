/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.helper

import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadControllerPlaybackTest {
    @Test
    fun configuredControllerPreparesOfflineMediaAndResetsSuspensionOnStop() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val failure = AtomicReference<PlaybackException?>()
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                failure.set(error)
            }
        }
        val control = LoadController(PlaybackBufferSettings.createLoadControl(PlaybackBufferSettings.saver))
        val bytes = pcmWave()
        val source = ProgressiveMediaSource.Factory(DataSource.Factory { ByteArrayDataSource(bytes) })
            // This is an in-memory data source: the URL selects streaming thresholds without I/O.
            .createMediaSource(MediaItem.fromUri("https://fixture.invalid/load-controller.wav"))
        var engine: ExoPlayer? = null
        try {
            instrumentation.runOnMainSync {
                engine = ExoPlayer.Builder(context).setLoadControl(control).build().apply {
                    addListener(listener)
                    setMediaSource(source)
                    prepare()
                }
            }
            awaitReadyWithBuffer(requireNotNull(engine), failure)
            instrumentation.runOnMainSync {
                val player = requireNotNull(engine)
                assertEquals(Player.STATE_READY, player.playbackState)
                assertFalse(player.playWhenReady)
                assertTrue(player.currentTracks.groups.isNotEmpty())
                assertEquals(20_000L, player.duration)
                assertTrue(player.bufferedPosition >= 1_000)
            }

            instrumentation.runOnMainSync {
                control.disablePreloadingOfCurrentTrack()
                requireNotNull(engine).stop()
                requireNotNull(engine).prepare()
            }
            awaitReadyWithBuffer(requireNotNull(engine), failure)
            instrumentation.runOnMainSync {
                assertEquals(Player.STATE_READY, requireNotNull(engine).playbackState)
                assertFalse(requireNotNull(engine).playWhenReady)
                assertEquals(1, requireNotNull(engine).mediaItemCount)
                assertTrue(requireNotNull(engine).bufferedPosition >= 1_000)
            }
        } finally {
            instrumentation.runOnMainSync {
                engine?.removeListener(listener)
                engine?.release()
            }
        }
    }

    private fun awaitReadyWithBuffer(player: ExoPlayer, failure: AtomicReference<PlaybackException?>) {
        val reached = CountDownLatch(1)
        val handler = Handler(Looper.getMainLooper())
        val snapshot = AtomicReference("No player snapshot received")
        // READY can use a fresher period buffer than the public PlaybackInfo snapshot. Paused
        // playback refreshes that snapshot on a later work tick, so observe the condition itself.
        val poll = object : Runnable {
            override fun run() {
                val state = player.playbackState
                val buffered = player.bufferedPosition
                snapshot.set("state=$state, loading=${player.isLoading}, bufferedMs=$buffered, positionMs=${player.currentPosition}, durationMs=${player.duration}")
                player.playerError?.let { failure.compareAndSet(null, it) }
                if (failure.get() != null || (state == Player.STATE_READY && buffered >= 1_000)) {
                    reached.countDown()
                } else {
                    handler.postDelayed(this, 50)
                }
            }
        }
        try {
            handler.post(poll)
            val completed = reached.await(15, TimeUnit.SECONDS)
            failure.get()?.let { throw AssertionError("Offline fixture playback failed: ${snapshot.get()}", it) }
            assertTrue("Configured ExoPlayer did not become READY with at least 1,000 ms buffered: ${snapshot.get()}", completed)
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { handler.removeCallbacks(poll) }
        }
    }

    private fun pcmWave(): ByteArray {
        val sampleRate = 8_000
        val payloadBytes = sampleRate * 20 * 2
        return ByteBuffer.allocate(44 + payloadBytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + payloadBytes)
            put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1) // PCM
            putShort(1) // mono
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(payloadBytes)
            // The remaining zeroed bytes are 20 seconds of deterministic PCM silence.
        }.array()
    }
}
