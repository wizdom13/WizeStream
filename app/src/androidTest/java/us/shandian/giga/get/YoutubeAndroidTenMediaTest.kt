/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.get

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.player.helper.PlayerDataSource
import org.schabi.newpipe.player.mediaitem.StreamInfoTag
import org.schabi.newpipe.player.resolver.PlaybackResolver
import org.schabi.newpipe.streams.io.StoredFileHelper
import org.schabi.newpipe.util.YoutubeReloadResponse
import us.shandian.giga.service.DownloadManagerService

/** Deterministic media after extraction. No live YouTube request or production network-policy change. */
@RunWith(AndroidJUnit4::class)
class YoutubeAndroidTenMediaTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val media by lazy {
        instrumentation.context.assets.open("native-pip/portrait.mp4.base64").use { Base64.decode(it.readBytes(), Base64.DEFAULT) }
    }

    @Test
    fun reloadThenPlayProgressiveYoutubeVideo() {
        val info = StreamInfo(ServiceList.YouTube.serviceId, WATCH, "", StreamType.VIDEO_STREAM, "1JvaVRAjkSI", "Fixture", 0)
        var requests = 0
        val stream = YoutubeReloadResponse.fetchWithRetry(
            info.serviceId,
            Callable {
                if (++requests == 1) throw ContentNotAvailableException("The page needs to be reloaded.")
                VideoStream.Builder().setId("18").setContent(MEDIA, true).setIsVideoOnly(false)
                    .setResolution("360p").setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP).setMediaFormat(MediaFormat.MPEG_4).build()
            },
            Runnable {}
        )
        assertEquals(2, requests)
        val data = object : PlayerDataSource(context, null) {
            override fun getYoutubeProgressiveMediaSourceFactory() = ProgressiveMediaSource.Factory { ByteArrayDataSource(media) }
        }
        val source = PlaybackResolver.buildMediaSource(data, stream, info, MEDIA, StreamInfoTag.of(info))
        val ready = CountDownLatch(1)
        val error = AtomicReference<PlaybackException>()
        lateinit var player: ExoPlayer
        instrumentation.runOnMainSync {
            player = ExoPlayer.Builder(context).build()
            player.volume = 0f
            player.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isPlaying) ready.countDown()
                }

                override fun onPlayerError(failure: PlaybackException) {
                    error.set(failure)
                    ready.countDown()
                }
            })
            player.setMediaSource(source)
            player.prepare()
            player.play()
        }
        try {
            assertTrue("Playback did not start", ready.await(20, TimeUnit.SECONDS))
            error.get()?.let { throw AssertionError("YouTube fixture playback failed", it) }
        } finally {
            instrumentation.runOnMainSync { player.release() }
        }
    }

    @Test
    fun downloadServiceBindsAndVideoMissionWritesTheOriginalBytes() {
        val bound = CountDownLatch(1)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                if (binder is DownloadManagerService.DownloadManagerBinder) bound.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        assertTrue(context.bindService(Intent(context, DownloadManagerService::class.java), connection, Context.BIND_AUTO_CREATE))
        try {
            assertTrue("Download service failed to start", bound.await(15, TimeUnit.SECONDS))
        } finally {
            context.unbindService(connection)
        }
        val dir = File(context.cacheDir, "youtube-mission-${UUID.randomUUID()}").apply { check(mkdir()) }
        val output = File(dir, "fixture.mp4").apply { check(createNewFile()) }
        val storage = StoredFileHelper(context, null, Uri.fromFile(output), "video")
        val bytes = media
        val mission = object : DownloadMission(arrayOf(MEDIA), storage, 'v', null) {
            var resourceProbed = false

            // The initializer probes each resource before the single-stream transfer.
            override fun openConnection(resource: Int, headRequest: Boolean, rangeStart: Long, rangeEnd: Long): HttpURLConnection {
                check(resource == 0 && headRequest)
                resourceProbed = true
                return openConnection(headRequest, rangeStart, rangeEnd)
            }

            override fun openConnection(headRequest: Boolean, rangeStart: Long, rangeEnd: Long): HttpURLConnection {
                check(rangeStart <= 0 || headRequest)
                return object : HttpURLConnection(URL(MEDIA)) {
                    override fun connect() = Unit
                    override fun disconnect() = Unit
                    override fun usingProxy() = false
                    override fun getResponseCode() = HTTP_OK
                    override fun getContentLength() = bytes.size
                    override fun getContentLengthLong() = bytes.size.toLong()
                    override fun getHeaderField(name: String?) = if (name.equals("Content-Length", true)) bytes.size.toString() else null
                    override fun getInputStream() = bytes.inputStream()
                }
            }
        }
        val done = CountDownLatch(1)
        mission.source = WATCH
        mission.threadCount = 1
        mission.metadata = File(dir, "pending").apply { check(createNewFile()) }
        mission.mHandler = Handler(Looper.getMainLooper()) {
            if (it.what == DownloadManagerService.MESSAGE_ERROR || it.what == DownloadManagerService.MESSAGE_FINISHED) done.countDown()
            true
        }
        try {
            mission.start()
            assertTrue("Download did not finish", done.await(20, TimeUnit.SECONDS))
            assertEquals(DownloadMission.ERROR_NOTHING, mission.errCode)
            assertTrue("The initializer did not probe the media resource", mission.resourceProbed)
            assertTrue(mission.isFinished)
            assertArrayEquals(bytes, output.readBytes())
        } finally {
            if (!mission.isFinished) mission.cancel(true)
            mission.threads.orEmpty().forEach { it.join(5_000) }
            dir.deleteRecursively()
        }
    }

    private companion object {
        const val WATCH = "https://www.youtube.com/watch?v=1JvaVRAjkSI"
        const val MEDIA = "https://example.invalid/videoplayback"
    }
}
