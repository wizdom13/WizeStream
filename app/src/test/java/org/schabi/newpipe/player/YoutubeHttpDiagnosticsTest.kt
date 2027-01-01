/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player as Media3Player
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.network.AppProxySelector
import org.schabi.newpipe.player.datasource.YoutubeHttpDataSource
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.resolver.VideoPlaybackResolver
import org.schabi.newpipe.player.video.VideoAdjustmentController
import org.schabi.newpipe.util.InfoCache

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class YoutubeHttpDiagnosticsTest {
    private val player = mock(Player::class.java)
    private val engine = mock(ExoPlayer::class.java)
    private val queue = mock(PlayQueue::class.java)
    private val item = youtubeItem()
    private val time = mock(EventTime::class.java)
    private val controller = PlayerErrorController(player, mock(PlayerEventDispatcher::class.java), mock(VideoPlaybackResolver::class.java))
    private val diagnostics = controller.youtubeHttpDiagnostics
    private val listener = diagnostics.listener(engine)
    private val spec = DataSpec.Builder()
        .setUri("https://private.example/media?sig=secret")
        .setHttpRequestHeaders(mapOf("Authorization" to "secret"))
        .build()
    private val info = LoadEventInfo.Builder(42, spec, 0).build()

    @Before
    fun setUp() {
        `when`(player.playQueue).thenReturn(queue)
        `when`(queue.item).thenReturn(item)
        `when`(player.getExoPlayer()).thenReturn(engine)
        `when`(player.exoPlayer).thenReturn(engine)
        `when`(player.videoAdjustments).thenReturn(mock(VideoAdjustmentController::class.java))
        ShadowLog.clear()
    }

    @Test
    fun carriesTheActualResponseFromTheDataSourceIntoTheTrackLog() {
        val url = URL("https://private.example/videoplayback?itag=140&c=VISIONOS&sig=secret")
        val connection = mock(HttpURLConnection::class.java)
        `when`(connection.url).thenReturn(url)
        `when`(connection.outputStream).thenReturn(ByteArrayOutputStream())
        `when`(connection.responseCode).thenReturn(403)
        `when`(connection.responseMessage).thenReturn("secret response")
        `when`(connection.errorStream).thenReturn("secret body".byteInputStream())
        mockStatic(AppProxySelector::class.java).use { connections ->
            connections.`when`<HttpURLConnection> { AppProxySelector.openConnection(url) }.thenReturn(connection)
            val source = YoutubeHttpDataSource.Factory().createDataSource()
            val failure = assertThrows(HttpDataSource.InvalidResponseCodeException::class.java) {
                source.open(spec.buildUpon().setUri(url.toString()).build())
            }
            source.close()
            listener.onLoadError(time, info, media(C.TRACK_TYPE_AUDIO), failure, true)
        }
        val warning = ShadowLog.getLogsForTag("YoutubeHttpDataSource").single { it.msg.contains("request rejected") }
        assertTrue(warning.msg.contains("status=403") && !warning.msg.contains("secret") && !warning.msg.contains("private.example"))
        assertEquals(listOf("YouTube HTTP rejected status=403 track=audio itag=140 attempt=1"), logs())
    }

    @Test
    fun reportsAudioAndVideoEvenWhenOnlyTheVideoErrorBecomesFatal() {
        val audio = media(C.TRACK_TYPE_AUDIO, C.DATA_TYPE_MEDIA_INITIALIZATION)
        listener.onLoadError(time, info, audio, rejection("140", 401), true)
        listener.onLoadError(time, info, media(), IOException("secret", rejection("398")), false)
        listener.onLoadError(time, info, media(), rejection("398"), true)
        assertEquals(
            listOf(
                "YouTube HTTP rejected status=401 track=audio itag=140 attempt=1",
                "YouTube HTTP rejected status=403 track=video itag=398 attempt=1",
                "YouTube HTTP rejected status=403 track=video itag=398 attempt=1"
            ),
            logs()
        )
    }

    @Test
    fun countsOnlyExecutedRefreshesAndConfirmsPlaybackOnceAfterSecondRefresh() {
        val main = shadowOf(Looper.getMainLooper())
        val error = PlaybackException("source", rejection("398"), PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        mockStatic(InfoCache::class.java).use { cache ->
            cache.`when`<InfoCache> { InfoCache.getInstance() }.thenReturn(mock(InfoCache::class.java))
            controller.onPlayerError(error)
            main.idle()
            listener.onLoadError(time, info, media(), rejection("398"), false)
            controller.onPlayerError(error)
            main.idleFor(Duration.ofMillis(999))
            verify(player).reloadPlayQueueManager()
            assertEquals("YouTube HTTP recovery attempt=1 resumed=false", logs().last())
            main.idleFor(Duration.ofMillis(1))
            verify(player, times(2)).reloadPlayQueueManager()
            listener.onPlaybackStateChanged(time, Media3Player.STATE_READY)
            listener.onIsPlayingChanged(time, false)
            listener.onIsPlayingChanged(time, true)
            assertEquals("YouTube HTTP refresh attempt=2", logs().last())
            `when`(engine.isPlaying).thenReturn(true)
            repeat(2) { listener.onIsPlayingChanged(time, true) }
            assertEquals(
                listOf(
                    "YouTube HTTP refresh attempt=1",
                    "YouTube HTTP rejected status=403 track=video itag=398 attempt=2",
                    "YouTube HTTP recovery attempt=1 resumed=false",
                    "YouTube HTTP refresh attempt=2",
                    "YouTube HTTP recovery attempt=2 resumed=true"
                ),
                logs()
            )
        }
    }

    @Test
    fun ignoresOldEnginesOtherWindowsAndSameUrlQueueReplacements() {
        diagnostics.refreshing(item)
        `when`(engine.isPlaying).thenReturn(true)
        `when`(player.getExoPlayer()).thenReturn(mock(ExoPlayer::class.java))
        listener.onIsPlayingChanged(time, true)
        listener.onLoadError(time, info, media(), rejection("398"), false)
        `when`(player.getExoPlayer()).thenReturn(engine)
        `when`(engine.currentMediaItemIndex).thenReturn(1)
        listener.onLoadError(time, info, media(), rejection("398"), false)
        listener.onIsPlayingChanged(time, true)
        `when`(engine.currentMediaItemIndex).thenReturn(0)
        val replacement = youtubeItem()
        `when`(queue.item).thenReturn(replacement)
        listener.onIsPlayingChanged(time, true)
        listener.onLoadError(time, info, media(), rejection("140"), false)
        assertEquals(
            listOf("YouTube HTTP refresh attempt=1", "YouTube HTTP rejected status=403 track=video itag=140 attempt=1"),
            logs()
        )
    }

    @Test
    fun resetAndCancellationCannotCreditTheNextPlayback() {
        diagnostics.refreshing(item)
        controller.resetRecovery()
        `when`(engine.isPlaying).thenReturn(true)
        listener.onIsPlayingChanged(time, true)
        diagnostics.refreshing(item)
        assertEquals(listOf("YouTube HTTP refresh attempt=1", "YouTube HTTP refresh attempt=1"), logs())
    }

    @Test
    fun limitsTrackAndItagFieldsToSafeValues() {
        val format = Format.Builder().setSampleMimeType("audio/mp4").setId("secret").build()
        val audio = media(C.TRACK_TYPE_UNKNOWN, format = format)
        listener.onLoadError(time, info, audio, rejection("140&sig=secret"), false)
        listener.onLoadError(time, info, media(C.TRACK_TYPE_DEFAULT), rejection("123456789"), true)
        assertEquals(
            listOf(
                "YouTube HTTP rejected status=403 track=audio itag=unknown attempt=1",
                "YouTube HTTP rejected status=403 track=unknown itag=unknown attempt=1"
            ),
            logs()
        )
    }

    @Test
    fun excludesNonMediaFailuresOtherServicesLiveAndLocalPlayback() {
        listener.onLoadError(time, info, media(), IOException("network"), false)
        listener.onLoadError(time, info, media(C.TRACK_TYPE_TEXT), rejection("140"), false)
        listener.onLoadError(time, info, media(dataType = C.DATA_TYPE_MANIFEST), rejection("140"), false)
        `when`(item.serviceId).thenReturn(ServiceList.SoundCloud.serviceId)
        listener.onLoadError(time, info, media(), rejection("398"), false)
        diagnostics.refreshing(item)
        `when`(item.serviceId).thenReturn(ServiceList.YouTube.serviceId)
        `when`(item.streamType).thenReturn(StreamType.LIVE_STREAM)
        diagnostics.refreshing(item)
        `when`(item.streamType).thenReturn(StreamType.AUDIO_STREAM)
        `when`(item.isLocalMedia).thenReturn(true)
        diagnostics.refreshing(item)
        assertTrue(logs().isEmpty())
    }

    private fun youtubeItem() = mock(PlayQueueItem::class.java).also {
        `when`(it.serviceId).thenReturn(ServiceList.YouTube.serviceId)
        `when`(it.streamType).thenReturn(StreamType.VIDEO_STREAM)
        `when`(it.url).thenReturn("https://private.example/item")
    }

    private fun rejection(itag: String, status: Int = 403) = HttpDataSource.InvalidResponseCodeException(
        status,
        "private.example?sig=secret",
        IOException("YouTube media request diagnostic: client=VISIONOS, itag=$itag, userAgent=secret"),
        mapOf("Authorization" to listOf("secret")),
        spec,
        "secret body".toByteArray()
    )

    private fun media(track: Int = C.TRACK_TYPE_VIDEO, dataType: Int = C.DATA_TYPE_MEDIA, format: Format? = null) = MediaLoadData(dataType, track, format, C.SELECTION_REASON_UNKNOWN, null, C.TIME_UNSET, C.TIME_UNSET)

    private fun logs() = ShadowLog.getLogsForTag(Player.TAG).map { it.msg }.filter { it.startsWith("YouTube HTTP ") }
}
