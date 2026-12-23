/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.get

import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.schabi.newpipe.download.DownloadMissionRequestFactory
import org.schabi.newpipe.download.DownloadSourcePolicy
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.player.helper.PlayerDataSource
import org.schabi.newpipe.player.mediaitem.StreamInfoTag
import org.schabi.newpipe.player.resolver.PlaybackResolver
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.postprocessing.Postprocessing
import us.shandian.giga.service.DownloadManagerService

/** Opt in with liveConventional=true. Set liveVideo to restrict the run to one video ID. */
@RunWith(Parameterized::class)
class YoutubeMediaRecoveryLiveTest(private val id: String) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun videos() = listOf("1JvaVRAjkSI", "TjE7xu6LiB0", "wnj4d6YAs0E", "zeQupUJUVmg")
    }

    private fun live(block: (StreamInfo, VideoStream, AudioStream?) -> Unit) {
        val args = InstrumentationRegistry.getArguments()
        // Run the same pair of checks for a single fixture on a dedicated emulator.
        args.getString("liveVideo")?.let { assumeTrue(it == id) }
        assumeTrue(args.getString("liveConventional") == "true")
        val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$id")
        val info = StreamInfo.getInfo(extractor)
        android.util.Log.i("MediaRecovery", "$id watch=${(extractor as? YoutubeStreamExtractor)?.watchMediaOutcome}")
        assertEquals(id, info.id)
        val muxed = info.videoStreams.firstOrNull { DownloadSourcePolicy.isProgressive(it) && !it.isVideoOnly() }
        val audio = info.audioStreams.firstOrNull {
            DownloadSourcePolicy.isProgressive(it) && it.format == org.schabi.newpipe.extractor.MediaFormat.M4A
        }
        val video = info.videoOnlyStreams.filter {
            DownloadSourcePolicy.isProgressive(it) && it.format == org.schabi.newpipe.extractor.MediaFormat.MPEG_4
        }.minByOrNull { kotlin.math.abs(it.height - 360) }
        val stream = muxed ?: video?.takeIf { audio != null }
            ?: DownloadSourcePolicy.hlsVideoFallback(info).firstOrNull()
            ?: error("No complete video source for $id")
        android.util.Log.i("MediaRecovery", "$id ${stream.deliveryMethod} paired=${stream.isVideoOnly()}")
        block(info, stream, audio.takeIf { stream.isVideoOnly() })
    }

    @Test
    fun playback() = live { info, stream, audio ->
        val data = PlayerDataSource(context, null)
        val tag = StreamInfoTag.of(info)
        val video = PlaybackResolver.buildMediaSource(data, stream, info, id, tag)
        val source = audio?.let {
            MergingMediaSource(video, PlaybackResolver.buildMediaSource(data, it, info, "$id-audio", tag))
        } ?: video
        val done = CountDownLatch(1)
        val failure = AtomicReference<PlaybackException>()
        lateinit var player: ExoPlayer
        instrumentation.runOnMainSync {
            player = ExoPlayer.Builder(context).build()
            player.volume = 0f
            player.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    failure.set(error)
                    done.countDown()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) done.countDown()
                }
            })
            player.setMediaSource(source)
            player.prepare()
            player.play()
        }
        try {
            assertTrue("Playback timeout for $id", done.await(info.duration + 120, TimeUnit.SECONDS))
            failure.get()?.let { throw AssertionError("Playback failed for $id", it) }
            instrumentation.runOnMainSync {
                assertTrue(player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO))
                assertTrue(player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO))
                assertTrue(player.currentPosition >= (info.duration - 2) * 1000)
                android.util.Log.i("MediaRecovery", "$id ended at ${player.currentPosition} ms, expected ${info.duration} s")
            }
        } finally {
            instrumentation.runOnMainSync { player.release() }
        }
    }

    @Test
    fun download() = live { info, stream, audio ->
        val request = DownloadMissionRequestFactory.forVideo(stream, audio, 0, 0, 1)
        val dir = File(context.cacheDir, "media-test-${UUID.randomUUID()}").apply { check(mkdir()) }
        val file = File(dir, "video.mp4").apply { check(createNewFile()) }
        val processor = request.postprocessingName?.let { Postprocessing.getAlgorithm(it, request.postprocessingArguments, info) }
        // This test constructs the mission directly, so supply the scratch directory
        // normally set by DownloadManagerService for separate audio and video tracks.
        processor?.setTemporalDir(dir)
        val mission = DownloadMission(request.urls, StoredFileHelper(context, null, Uri.fromFile(file), "video"), request.kind, processor)
        mission.resourceRequestHeaders = request.requestHeaders
        mission.recoveryInfo = request.recoveryInfo.toTypedArray()
        val done = CountDownLatch(1)
        mission.source = info.url
        mission.threadCount = request.threads
        mission.metadata = File(dir, "pending").apply { check(createNewFile()) }
        mission.mHandler = Handler(Looper.getMainLooper()) {
            if (it.what == DownloadManagerService.MESSAGE_ERROR || it.what == DownloadManagerService.MESSAGE_FINISHED) done.countDown()
            true
        }
        val media = MediaExtractor()
        try {
            mission.start()
            assertTrue("Download timeout for $id", done.await(10, TimeUnit.MINUTES))
            assertEquals(DownloadMission.ERROR_NOTHING, mission.errCode)
            assertTrue(mission.isFinished)
            media.setDataSource(file.absolutePath)
            val types = (0 until media.trackCount).map {
                val format = media.getTrackFormat(it)
                assertTrue(format.getLong(MediaFormat.KEY_DURATION) >= (info.duration - 2) * 1_000_000L)
                format.getString(MediaFormat.KEY_MIME)
            }
            assertTrue(types.any { it?.startsWith("video/") == true } && types.any { it?.startsWith("audio/") == true })
            android.util.Log.i("MediaRecovery", "$id downloaded ${file.length()} bytes, tracks=$types")
        } finally {
            media.release()
            if (!mission.isFinished) mission.cancel(true)
            mission.threads.orEmpty().forEach { it.join(5_000) }
            dir.deleteRecursively()
        }
    }
}
