/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.playlist

import android.content.Context
import androidx.annotation.WorkerThread
import java.net.URI
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.download.OfflinePlaybackMetadata
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeStreamLinkHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.playqueue.PlayQueueItem

/** A provider identity and display snapshot, independent of a downloaded file's playback URI. */
internal data class LocalLikeSource(val stream: StreamEntity) {
    fun info(): StreamInfo = StreamInfo(stream.serviceId, stream.url, stream.url, stream.title).apply {
        streamType = stream.streamType
        duration = stream.duration
        uploaderName = stream.uploader
        uploaderUrl = stream.uploaderUrl
        thumbnailUrl = stream.thumbnailUrl
    }

    companion object {
        private val types = setOf(
            StreamType.VIDEO_STREAM,
            StreamType.AUDIO_STREAM,
            StreamType.LIVE_STREAM,
            StreamType.AUDIO_LIVE_STREAM,
            StreamType.POST_LIVE_STREAM,
            StreamType.POST_LIVE_AUDIO_STREAM
        )

        fun from(info: StreamInfo): LocalLikeSource? = from(StreamEntity(info))

        fun from(stream: StreamEntity): LocalLikeSource? {
            if (stream.isLocalMedia || stream.isRadio || stream.isLiveTv || stream.streamType !in types) return null
            val url = canonicalUrl(stream.serviceId, stream.url) ?: return null
            return LocalLikeSource(
                stream.copy(
                    uid = 0,
                    url = url,
                    title = stream.title.take(4096),
                    uploader = stream.uploader.take(4096),
                    uploaderUrl = stream.uploaderUrl?.take(8192),
                    thumbnailUrl = stream.thumbnailUrl?.take(8192),
                    uploaderAvatarUrl = stream.uploaderAvatarUrl?.take(8192)
                )
            )
        }

        @WorkerThread
        fun downloaded(context: Context, item: PlayQueueItem): LocalLikeSource? {
            if (!item.isLocalMedia) return null
            val resolved = OfflinePlaybackMetadata.resolve(context, item.url)
            if (!resolved.verifiedDownload || resolved.staleDownload || resolved.identity.isEmpty()) return null
            val info = resolved.sourceInfo ?: return null
            // Only this verified download path may remove the application's export marker.
            val sourceUrl = withoutExportMarker(info.url)
            val entity = StreamEntity(info).copy(
                url = sourceUrl,
                // The saved duration of a selected export describes the clip, not its source.
                duration = if (sourceUrl == info.url) info.duration else 0,
                thumbnailUrl = item.localThumbnailUrl
            )
            return from(entity)
        }

        internal fun canonicalUrl(serviceId: Int, url: String): String? {
            if (serviceId < 0 || url.length !in 1..8192) return null
            val parsed = runCatching { URI(url) }.getOrNull() ?: return null
            if (parsed.scheme !in setOf("http", "https") || parsed.host.isNullOrBlank()) return null
            return if (serviceId == ServiceList.YouTube.serviceId) {
                // The provider's link handler recognizes aliases; filenames never supply identity.
                runCatching { YoutubeStreamLinkHandlerFactory.getInstance().fromUrl(url).url }.getOrDefault(url)
            } else {
                url
            }
        }

        internal fun withoutExportMarker(url: String): String {
            val start = url.indexOf('#')
            if (start < 0) return url
            val fragment = url.substring(start + 1).split('&').filterNot { it.startsWith("wizestream-segments=") }
            return url.substring(0, start) + if (fragment.isEmpty()) "" else "#" + fragment.joinToString("&")
        }
    }
}
