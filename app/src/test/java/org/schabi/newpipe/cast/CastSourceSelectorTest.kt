/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.cast.CastLoadDiagnostics.SourceKind
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

class CastSourceSelectorTest {
    @Test
    fun completeManifestWinsAndInvalidMasterDoesNotHidePlayableVariants() {
        val info = info().apply {
            hlsUrl = "https://media.example/master.m3u8"
            videoStreams = listOf(video(DeliveryMethod.HLS))
        }
        assertEquals("https://media.example/master.m3u8", select(info)?.url)
        info.hlsUrl = "file:///private/master.m3u8"
        assertEquals("https://media.example/video", select(info)?.url)
        assertEquals("application/vnd.apple.mpegurl", select(info)?.contentType)
        assertEquals(SourceKind.HLS, select(info)?.kind)
    }

    @Test
    fun progressiveMuxedVideoAndFullDashManifestRemainSupported() {
        val info = info().apply {
            videoStreams = listOf(video(DeliveryMethod.PROGRESSIVE_HTTP))
            dashMpdUrl = "https://media.example/manifest.mpd"
        }
        assertEquals(SourceKind.PROGRESSIVE, select(info)?.kind)
        assertEquals("video/mp4", select(info)?.contentType)
        info.videoStreams = listOf(video(DeliveryMethod.PROGRESSIVE_HTTP, videoOnly = true))
        assertEquals(SourceKind.DASH, select(info)?.kind)
        assertEquals("application/dash+xml", select(info)?.contentType)
    }

    @Test
    fun castPrefersCompleteProgressiveMp4OnlyForOnDemandVideo() {
        val info = info().apply {
            hlsUrl = "https://media.example/master.m3u8"
            videoStreams = listOf(video(DeliveryMethod.PROGRESSIVE_HTTP))
        }
        assertEquals(SourceKind.PROGRESSIVE, CastSourceSelector.select(info, true) { 0 }?.kind)
        assertEquals(SourceKind.HLS, select(info)?.kind)
        info.streamType = StreamType.LIVE_STREAM
        assertEquals(SourceKind.HLS, CastSourceSelector.select(info, true) { 0 }?.kind)
        info.streamType = StreamType.VIDEO_STREAM
        info.videoStreams = listOf(video(DeliveryMethod.PROGRESSIVE_HTTP, videoOnly = true))
        assertEquals(SourceKind.HLS, CastSourceSelector.select(info, true) { 0 }?.kind)
    }

    @Test
    fun partialOrUnsupportedVideoStreamsDoNotFallBackToAudioOnly() {
        val info = info().apply {
            videoStreams = listOf(video(DeliveryMethod.DASH), video(DeliveryMethod.SABR))
            audioStreams = listOf(audio(DeliveryMethod.PROGRESSIVE_HTTP))
        }
        assertNull(select(info))
    }

    @Test
    fun audioHlsUsesManifestMimeAndSkipsUnsupportedDeliveryMethods() {
        val info = info(StreamType.AUDIO_STREAM).apply {
            audioStreams = listOf(audio(DeliveryMethod.DASH), audio(DeliveryMethod.SABR), audio(DeliveryMethod.HLS))
        }
        assertEquals("application/vnd.apple.mpegurl", select(info)?.contentType)
        assertEquals(SourceKind.HLS, select(info)?.kind)
        info.audioStreams = listOf(audio(DeliveryMethod.PROGRESSIVE_HTTP))
        assertEquals(SourceKind.AUDIO, select(info)?.kind)
        assertEquals("audio/mp4", select(info)?.contentType)
    }

    @Test
    fun invalidUrlsAndEmbeddedCredentialsAreNotSentToAReceiver() {
        for (url in listOf("content://local/audio", "https://user:secret@media.example/audio", "https://", "not a url")) {
            val info = info(StreamType.AUDIO_STREAM).apply {
                audioStreams = listOf(audio(DeliveryMethod.PROGRESSIVE_HTTP, url))
            }
            assertNull(select(info))
        }
    }

    private fun select(info: StreamInfo) = CastSourceSelector.select(info) { 0 }

    private fun info(type: StreamType = StreamType.VIDEO_STREAM) = StreamInfo(0, "fixture", "https://example.com/watch", "Fixture").apply {
        streamType = type
        videoStreams = emptyList()
        audioStreams = emptyList()
    }

    private fun video(method: DeliveryMethod, videoOnly: Boolean = false) = VideoStream.Builder()
        .setId("video").setContent("https://media.example/video", true)
        .setMediaFormat(MediaFormat.MPEG_4).setDeliveryMethod(method)
        .setIsVideoOnly(videoOnly).setResolution("360p").build()

    private fun audio(method: DeliveryMethod, url: String = "https://media.example/audio") = AudioStream.Builder()
        .setId("audio").setContent(url, true).setMediaFormat(MediaFormat.M4A)
        .setDeliveryMethod(method).build()
}
