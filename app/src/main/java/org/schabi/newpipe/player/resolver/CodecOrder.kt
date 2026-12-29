// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.resolver

import android.content.Context
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.preference.PreferenceManager
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.player.helper.VideoCodecPolicy

internal object CodecOrder {
    private val types = mapOf("av1" to MimeTypes.VIDEO_AV1, "avc" to MimeTypes.VIDEO_H264, "vp9" to MimeTypes.VIDEO_VP9, "hevc" to MimeTypes.VIDEO_H265)

    internal fun parse(setting: String?, av1: Boolean): List<String> {
        val order = setting.orEmpty().split(',')
        if (order.size != types.size || order.toSet() != types.keys) return emptyList()
        return order.filter { av1 || it != "av1" }.map { types.getValue(it) }
    }

    private fun order(context: Context) = parse(PreferenceManager.getDefaultSharedPreferences(context).getString("video_codec_priority", null), VideoCodecPolicy.allowsAv1(context))

    private fun playable(context: Context, stream: VideoStream, mime: String): Boolean {
        if (stream.height <= 0 || stream.width <= 0 || MimeTypes.getVideoMediaMimeType(stream.codec) != mime) return false
        val format = Format.Builder().setSampleMimeType(mime).setCodecs(stream.codec)
            .setWidth(stream.width).setHeight(stream.height).setFrameRate(stream.fps.toFloat()).build()
        return try {
            MediaCodecSelector.DEFAULT.getDecoderInfos(mime, false, false).any { it.isFormatSupported(context, format) }
        } catch (_: Exception) {
            false
        }
    }

    fun select(context: Context, streams: List<VideoStream>, index: Int): Int {
        val current = streams.getOrNull(index) ?: return index
        for (mime in order(context)) {
            val candidate = streams.indexOfFirst {
                it.height == current.height && it.width == current.width && it.fps == current.fps &&
                    it.isVideoOnly == current.isVideoOnly && playable(context, it, mime)
            }
            if (candidate >= 0) return candidate
        }
        return index
    }

    @JvmStatic
    fun adaptive(context: Context, streams: List<VideoStream>, limit: String?, initial: List<VideoStream>): List<VideoStream> {
        if (initial.isEmpty()) return initial
        for (mime in order(context)) {
            val group = AdaptiveVideoQuality.youtubeCandidates(streams.filter { playable(context, it, mime) }, limit)
            if (initial.all { old -> group.any { it.height == old.height && it.fps == old.fps } }) return group
        }
        return initial
    }
}
