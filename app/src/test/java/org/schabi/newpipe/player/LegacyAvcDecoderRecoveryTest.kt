/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import androidx.media3.common.PlaybackException
import java.util.Optional
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.resolver.VideoPlaybackResolver

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [25])
class LegacyAvcDecoderRecoveryTest {
    @Test
    fun legacyAvcInputBufferFailureRetriesAnotherRepresentationOnlyOnce() {
        val player = mock(Player::class.java)
        val dispatcher = mock(PlayerEventDispatcher::class.java)
        val resolver = mock(VideoPlaybackResolver::class.java)
        val queue = mock(PlayQueue::class.java)
        val item = mock(PlayQueueItem::class.java)
        val metadata = mock(MediaItemTag::class.java)
        val failed = videoStream(137, "avc1.640028")
        val lower = videoStream(136, "avc1.4d401f")
        val quality = quality(listOf(failed, lower), 0)
        val controller = PlayerErrorController(player, dispatcher, resolver)
        val url = "https://www.youtube.com/watch?v=gsOshIDeF3A"

        `when`(player.playQueue).thenReturn(queue)
        `when`(queue.item).thenReturn(item)
        `when`(item.serviceId).thenReturn(ServiceList.YouTube.serviceId)
        `when`(item.url).thenReturn(url)
        `when`(player.currentMetadata).thenReturn(metadata)
        `when`(metadata.maybeQuality).thenReturn(Optional.of(quality))
        `when`(player.selectedVideoStream).thenReturn(Optional.of(failed))

        val error = legacyInputBufferFailure()
        assertTrue(recover(controller, error))
        assertFalse(recover(controller, error))

        verify(resolver, times(1)).rejectVideoStreamForCurrentItem(url, 137)
        verify(resolver, never()).rejectVideoCodecFamilyForStream(anyString(), anyString())
        verify(player, times(1)).setRecovery()
        verify(player, times(1)).reloadPlayQueueManager()
    }

    private fun recover(
        controller: PlayerErrorController,
        error: PlaybackException
    ): Boolean {
        val method = PlayerErrorController::class.java.getDeclaredMethod(
            "tryRecoverFromYouTubeVideoDecoderFailure",
            PlaybackException::class.java
        ).apply { isAccessible = true }
        return method.invoke(controller, error) as Boolean
    }

    private fun legacyInputBufferFailure(): PlaybackException {
        val codecFailure = IllegalStateException().apply {
            stackTrace = arrayOf(
                StackTraceElement(
                    "android.media.MediaCodec",
                    "dequeueInputBuffer",
                    "MediaCodec.java",
                    2507
                )
            )
        }
        return PlaybackException(
            "MediaCodecVideoRenderer error",
            codecFailure,
            PlaybackException.ERROR_CODE_DECODING_FAILED
        )
    }

    private fun videoStream(itag: Int, codec: String): VideoStream = mock(VideoStream::class.java)
        .also { stream ->
            `when`(stream.itag).thenReturn(itag)
            `when`(stream.codec).thenReturn(codec)
        }

    private fun quality(
        streams: List<VideoStream>,
        selectedIndex: Int
    ): MediaItemTag.Quality {
        val factory = MediaItemTag.Quality::class.java.getDeclaredMethod(
            "of",
            List::class.java,
            Int::class.javaPrimitiveType
        ).apply { isAccessible = true }
        return factory.invoke(null, streams, selectedIndex) as MediaItemTag.Quality
    }
}
