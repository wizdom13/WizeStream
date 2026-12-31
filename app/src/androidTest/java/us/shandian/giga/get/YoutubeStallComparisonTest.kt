/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.get

import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.download.DownloadSourcePolicy
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.player.helper.PlayerDataSource
import org.schabi.newpipe.player.mediaitem.StreamInfoTag
import org.schabi.newpipe.player.resolver.PlaybackResolver

/** Opt in with compareStall=true on an isolated test device. Use the same AAC track
 * and the first 70 seconds of the same video, with no seek or codec fallback.
 */
@RunWith(Parameterized::class)
class YoutubeStallComparisonTest(private val codec: String) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun formats() = listOf("avc", "av01", "vp9")
    }

    @Test
    fun playThroughMinuteBoundary() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("compareStall") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val id = "YFTj6apD8uU"
        val info = StreamInfo.getInfo(ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$id"))
        assertEquals(id, info.id)
        val video = info.videoOnlyStreams.firstOrNull {
            val code = it.codec.orEmpty().lowercase()
            it.height == 720 && DownloadSourcePolicy.isProgressive(it) &&
                (code.startsWith(codec) || codec == "vp9" && code.startsWith("vp09"))
        }
        assumeTrue("No matching 720p $codec track", video != null)
        val audio = info.audioStreams.firstOrNull {
            it.format == org.schabi.newpipe.extractor.MediaFormat.M4A && DownloadSourcePolicy.isProgressive(it)
        }
        assumeTrue("No matching M4A track", audio != null)
        val data = PlayerDataSource(context, null)
        val tag = StreamInfoTag.of(info)
        val source = MergingMediaSource(
            PlaybackResolver.buildMediaSource(data, requireNotNull(video), info, "$id-$codec", tag),
            PlaybackResolver.buildMediaSource(data, requireNotNull(audio), info, "$id-audio", tag)
        )
        val done = CountDownLatch(1)
        val failure = AtomicReference<PlaybackException>()
        val handler = Handler(Looper.getMainLooper())
        lateinit var player: ExoPlayer
        val poll = object : Runnable {
            override fun run() {
                val position = player.currentPosition
                if (position in 50_000L..70_500L) {
                    android.util.Log.i(
                        "StallComparison",
                        "$codec position=$position buffer=${player.totalBufferedDuration} state=${player.playbackState} " +
                            "frames=${player.videoDecoderCounters?.renderedOutputBufferCount}"
                    )
                }
                if (position >= 70_000 || player.playbackState == Player.STATE_ENDED) {
                    done.countDown()
                } else {
                    handler.postDelayed(this, 250)
                }
            }
        }
        val scenario = ActivityScenario.launch(AboutActivity::class.java)
        scenario.onActivity { activity ->
            val surface = SurfaceView(activity)
            activity.setContentView(surface)
            player = ExoPlayer.Builder(activity).build()
            player.setVideoSurfaceView(surface)
            player.volume = 0f
            player.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    failure.set(error)
                    done.countDown()
                }
            })
            player.setMediaSource(source)
            player.prepare()
            player.play()
            handler.post(poll)
        }
        try {
            assertTrue("Timeout on $codec", done.await(120, TimeUnit.SECONDS))
            failure.get()?.let { throw AssertionError("Playback failed with ${it.errorCodeName}") }
            instrumentation.runOnMainSync {
                assertTrue(player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO))
                assertTrue(player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO))
                assertTrue(player.currentPosition >= 70_000)
                assertTrue((player.videoDecoderCounters?.renderedOutputBufferCount ?: 0) > 0)
            }
        } finally {
            instrumentation.runOnMainSync {
                handler.removeCallbacks(poll)
                player.release()
            }
            scenario.close()
        }
    }
}
