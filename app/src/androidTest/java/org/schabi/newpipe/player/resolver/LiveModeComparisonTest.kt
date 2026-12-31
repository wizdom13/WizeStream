/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.resolver

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceView
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.player.helper.PlayerDataSource

/** Supply compareLiveId on a dedicated device. Both modes need a currently active broadcast. */
class LiveModeComparisonTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun normalLive() = observe(normal = true, speed = 1f)

    @Test fun fullLive() = observe(normal = false, speed = 1f)

    @Test fun acceleratedDvr() = observe(normal = false, speed = 4.5f)

    private fun observe(normal: Boolean, speed: Float) {
        val id = InstrumentationRegistry.getArguments().getString("compareLiveId").orEmpty()
        assumeTrue(Regex("[a-zA-Z0-9_-]{11}").matches(id))
        val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$id")
        val info = StreamInfo.getInfo(extractor)
        assertEquals(id, info.id)
        assumeTrue("Active DASH and HLS sources required", info.dashMpdUrl.isNotBlank() && info.hlsUrl.isNotBlank())
        val data = PlayerDataSource(instrumentation.targetContext, null)
        data.setNormalLive(info.url, normal)
        val source = requireNotNull(PlaybackResolver.maybeBuildLiveMediaSource(data, info, false, !normal))
        val done = CountDownLatch(1)
        val handler = Handler(Looper.getMainLooper())
        var started = 0L
        var stalls = 0
        var failure = 0
        val tag = "LiveModeComparison"
        val mode = if (normal) "normal" else "full"
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            lateinit var player: ExoPlayer
            val sample = object : Runnable {
                override fun run() {
                    val elapsed = SystemClock.elapsedRealtime() - started
                    Log.i(
                        tag,
                        "$mode speed=${player.playbackParameters.speed} elapsed=$elapsed position=${player.currentPosition} " +
                            "duration=${player.duration} offset=${player.currentLiveOffset} buffer=${player.totalBufferedDuration} " +
                            "height=${player.videoFormat?.height} state=${player.playbackState} frames=${player.videoDecoderCounters?.renderedOutputBufferCount}"
                    )
                    if (elapsed >= 80_000) done.countDown() else handler.postDelayed(this, 1000)
                }
            }
            scenario.onActivity { activity ->
                val surface = SurfaceView(activity)
                activity.setContentView(surface)
                player = ExoPlayer.Builder(activity).build()
                player.setVideoSurfaceView(surface)
                player.volume = 0f
                player.addAnalyticsListener(object : AnalyticsListener {
                    override fun onLoadError(
                        eventTime: AnalyticsListener.EventTime,
                        loadEventInfo: LoadEventInfo,
                        mediaLoadData: MediaLoadData,
                        error: IOException,
                        wasCanceled: Boolean
                    ) {
                        val status = generateSequence<Throwable>(error) { it.cause }.take(8)
                            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode ?: 0
                        Log.i(tag, "$mode track=${mediaLoadData.trackType} status=$status cancelled=$wasCanceled")
                    }
                })
                player.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        failure = error.errorCode
                        done.countDown()
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED) done.countDown()
                        if (started != 0L && playbackState == Player.STATE_BUFFERING) stalls++
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying && started == 0L) {
                            started = SystemClock.elapsedRealtime()
                            handler.post(sample)
                        }
                    }
                })
                player.setMediaSource(source)
                if (speed > 1f) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setMaxVideoSize(640, 360).setMinVideoSize(1, 360).build()
                    player.seekTo(0L)
                }
                player.setPlaybackSpeed(speed)
                player.prepare()
                player.play()
            }
            try {
                assertTrue("Live observation timeout", done.await(125, TimeUnit.SECONDS))
                instrumentation.runOnMainSync {
                    assertEquals(0, failure)
                    assertTrue(player.isCurrentMediaItemLive)
                    assertTrue(player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO))
                    assertTrue((player.videoDecoderCounters?.renderedOutputBufferCount ?: 0) > 0)
                    assertEquals(speed, player.playbackParameters.speed, 0f)
                    if (speed > 1f) {
                        assertTrue(player.isCurrentMediaItemSeekable)
                        assertEquals(360, player.videoFormat?.height)
                    }
                    assertTrue(started != 0L && SystemClock.elapsedRealtime() - started >= 80_000)
                    assertEquals("Rebuffering after playback started", 0, stalls)
                }
            } finally {
                instrumentation.runOnMainSync {
                    handler.removeCallbacks(sample)
                    player.release()
                }
            }
        }
    }
}
