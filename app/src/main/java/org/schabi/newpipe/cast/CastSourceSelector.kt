/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.cast

import java.net.URI
import org.schabi.newpipe.cast.CastLoadDiagnostics.SourceKind
import org.schabi.newpipe.cast.FCastManager.CastSource
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.util.StreamTypeUtil

/** Cast receivers need a complete, remotely accessible stream, not a phone-only resolver input. */
internal object CastSourceSelector {
    private const val HLS_MIME = "application/vnd.apple.mpegurl"
    private const val DASH_MIME = "application/dash+xml"

    fun select(
        info: StreamInfo,
        preferProgressiveMp4: Boolean = false,
        preferredVideo: (MutableList<VideoStream>) -> Int
    ): CastSource? {
        val service = info.serviceId
        val videos = info.videoStreams.orEmpty()
        val progressive = videos.filter {
            it.isUrl && !it.isVideoOnly && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                httpUrl(it.content) != null
        }.toMutableList()
        // Cast receivers commonly support muxed MP4 without a separate manifest or adaptation
        // set. Prefer this path for on-demand media, not for a live presentation.
        if (preferProgressiveMp4 && !StreamTypeUtil.isLiveStream(info.streamType)) {
            val mp4 = progressive.filter { it.format == MediaFormat.MPEG_4 }.toMutableList()
            if (mp4.isNotEmpty()) {
                val video = mp4[preferredVideo(mp4).coerceIn(0, mp4.lastIndex)]
                return CastSource(video.content, "video/mp4", SourceKind.PROGRESSIVE, service)
            }
        }
        httpUrl(info.hlsUrl)?.let { return CastSource(it, HLS_MIME, SourceKind.HLS, service) }
        if (progressive.isNotEmpty()) {
            val video = progressive[preferredVideo(progressive).coerceIn(0, progressive.lastIndex)]
            return CastSource(video.content, video.format?.mimeType ?: "video/mp4", SourceKind.PROGRESSIVE, service)
        }
        httpUrl(info.dashMpdUrl)?.let { return CastSource(it, DASH_MIME, SourceKind.DASH, service) }
        val hlsVariants = videos.filter {
            it.isUrl && !it.isVideoOnly && it.deliveryMethod == DeliveryMethod.HLS &&
                httpUrl(it.content) != null
        }.toMutableList()
        if (hlsVariants.isNotEmpty()) {
            val video = hlsVariants[preferredVideo(hlsVariants).coerceIn(0, hlsVariants.lastIndex)]
            return CastSource(video.content, HLS_MIME, SourceKind.HLS, service)
        }

        // A video request must not silently become audio-only on the receiver. In particular,
        // individual YouTube DASH/OTF and SABR URLs cannot be loaded as complete media files.
        if (!StreamTypeUtil.isAudio(info.streamType)) return null
        return info.audioStreams.orEmpty().firstNotNullOfOrNull { audioSource(it, service) }
    }

    private fun audioSource(stream: AudioStream, service: Int): CastSource? {
        if (!stream.isUrl) return null
        val url = httpUrl(stream.content) ?: return null
        return when (stream.deliveryMethod) {
            DeliveryMethod.PROGRESSIVE_HTTP -> CastSource(url, stream.format?.mimeType ?: "audio/mp4", SourceKind.AUDIO, service)
            DeliveryMethod.HLS -> CastSource(url, HLS_MIME, SourceKind.HLS, service)
            else -> null
        }
    }

    private fun httpUrl(value: String?): String? {
        if (value.isNullOrBlank()) return null
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        return value.takeIf {
            (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
                !uri.host.isNullOrBlank() && uri.rawUserInfo == null
        }
    }
}
