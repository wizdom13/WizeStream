/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.helper

import androidx.media3.common.Format
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.player.LiveQualityController

class VideoQualityLabelsTest {
    @Test
    fun normalVideoChoicesShowTheCodecAlongsideResolutionAndContainer() {
        for ((codec, label) in listOf("avc1.640028" to "H264", "vp09.00.51.08" to "VP9", "hvc1.1.6.L120" to "HEVC", "av01.0.08M.08" to "AV1", "vp8" to "VP8")) {
            assertEquals("1080p · $label", VideoQualityLabels.stream(stream(codec)))
            assertEquals("MPEG-4 1080p · $label", VideoQualityLabels.menu(stream(codec)))
        }
    }

    @Test
    fun legacyAv1LabelsDoNotDuplicateTheCodecOrLoseFpsAndBitrateVariant() {
        assertEquals("1080p60 · AV1", VideoQualityLabels.stream(stream("av01", "1080p60 AV1")))
        assertEquals("1080p50 High · AV1", VideoQualityLabels.stream(stream("av01", "1080p50 AV1 High")))
        assertEquals("1080p50 AV1 High", stream("av01", "1080p50 AV1 High").resolution)
    }

    @Test
    fun liveAndDecoderLabelsUseTheSameCodecAndResolutionOrder() {
        val format = Format.Builder().setHeight(720).setWidth(1280).setFrameRate(60f).setCodecs("mp4a.40.2, avc1.640028").build()
        assertEquals("720p60 · H264", VideoQualityLabels.format(format))
        assertEquals("720p60 · H264", LiveQualityController.optionFromFormat(format)?.label)
        assertEquals("720p60 · H264", VideoQualityLabels.stream(stream("avc1.640028", "720p60")))
    }

    @Test
    fun specificVideoMimeCanIdentifyCodecButContainerAndAudioCannot() {
        assertEquals("1080p · HEVC", VideoQualityLabels.format(Format.Builder().setHeight(1080).setSampleMimeType("video/hevc").build()))
        assertEquals("720p", VideoQualityLabels.format(Format.Builder().setHeight(720).setSampleMimeType("video/mp4").build()))
        assertEquals("MPEG-4 1080p", VideoQualityLabels.menu(stream("")))
        assertNull(VideoQualityLabels.codec("mp4a.40.2, opus"))
        assertNull(VideoQualityLabels.codec(null, "video/webm"))
        assertNull(VideoQualityLabels.format(Format.Builder().setCodecs("avc1").build()))
    }

    @Test
    fun codecNormalizationIsStableAcrossLocalesAndAliases() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("H264", VideoQualityLabels.codec("AVC3.640028"))
            assertEquals("HEVC", VideoQualityLabels.codec("H.265"))
            assertEquals("Theora", VideoQualityLabels.codec("theora"))
        } finally {
            Locale.setDefault(original)
        }
    }

    private fun stream(codec: String, resolution: String = "1080p"): VideoStream = VideoStream.Builder()
        .setId("video")
        .setContent("https://example.test/video", true)
        .setMediaFormat(MediaFormat.MPEG_4)
        .setResolution(resolution)
        .setCodec(codec)
        .setIsVideoOnly(true)
        .build()
}
