/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.helper

import androidx.media3.common.Format
import java.util.Locale
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.player.LiveQualityController

/** Codec labels use stream/decoder metadata; a container alone cannot identify the video codec. */
object VideoQualityLabels {
    @JvmStatic
    fun menu(stream: VideoStream): String = listOfNotNull(
        MediaFormat.getNameById(stream.formatId)?.takeIf { it.isNotBlank() },
        this.stream(stream).takeIf { it.isNotBlank() }
    ).joinToString(" ")

    @JvmStatic
    fun stream(stream: VideoStream): String = withCodec(stream.resolution, codec(stream.codec))

    @JvmStatic
    fun format(format: Format?): String? {
        val resolution = LiveQualityController.resolutionFromFormat(format) ?: return null
        return withCodec(resolution, codec(format?.codecs, format?.sampleMimeType))
    }

    @JvmStatic
    fun withCodec(resolution: String, codec: String?): String {
        if (codec.isNullOrBlank()) return resolution
        // Older extractor resolution labels already include AV1 (and sometimes "High").
        val size = resolution.replace(Regex("(?i)\\b${Regex.escape(codec)}\\b"), "").replace(Regex("\\s+"), " ").trim()
        return if (size.isEmpty()) codec else "$size · $codec"
    }

    @JvmStatic
    @JvmOverloads
    fun codec(codecs: String?, mimeType: String? = null): String? {
        val families = codecs.orEmpty().split(',').map {
            val token = it.trim().lowercase(Locale.ROOT)
            if (token == "h.264" || token == "h.265") token.replace(".", "") else token.substringBefore('.')
        }.filter(String::isNotEmpty)
        families.firstNotNullOfOrNull { family ->
            when (family) {
                "av01", "av1" -> "AV1"
                "vp09", "vp9" -> "VP9"
                "vp08", "vp8" -> "VP8"
                "avc1", "avc2", "avc3", "avc4", "avc", "h264" -> "H264"
                "hev1", "hvc1", "hevc", "h265" -> "HEVC"
                "dvhe", "dvh1", "dvav", "dva1" -> "Dolby Vision"
                "mp4v" -> "MPEG4"
                "s263", "h263" -> "H263"
                "theora" -> "Theora"
                else -> null
            }
        }?.let { return it }
        when (mimeType?.lowercase(Locale.ROOT)) {
            "video/av01" -> "AV1"
            "video/avc" -> "H264"
            "video/hevc" -> "HEVC"
            "video/x-vnd.on2.vp9" -> "VP9"
            "video/x-vnd.on2.vp8" -> "VP8"
            "video/dolby-vision" -> "Dolby Vision"
            "video/mp4v-es" -> "MPEG4"
            "video/3gpp" -> "H263"
            else -> null
        }?.let { return it }
        return families.firstOrNull { it !in NON_VIDEO_FAMILIES && it.matches(Regex("[a-z0-9_-]{1,20}")) }?.uppercase(Locale.ROOT)
    }

    private val NON_VIDEO_FAMILIES = setOf("mp4a", "aac", "ac-3", "ec-3", "ac-4", "opus", "vorbis", "flac", "mp3", "mp4", "webm")
}
