/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import java.net.URI
import java.util.Locale
import org.schabi.newpipe.extractor.MediaFormat

/** Advertise known progressive containers; never reinterpret a manifest as a direct media file. */
internal object RssMedia {
    fun mimeType(url: String, supplied: String): String? {
        val normalized = when (supplied) {
            "audio/mp3", "audio/x-mp3", "audio/mpeg3", "audio/x-mpeg" -> "audio/mpeg"
            "audio/m4a", "audio/x-m4a" -> "audio/mp4"
            "application/ogg", "audio/vorbis", "audio/x-ogg" -> "audio/ogg"
            else -> supplied
        }
        if (normalized in MIME_TYPES) return normalized
        if (normalized.isNotEmpty() && normalized !in setOf("application/octet-stream", "binary/octet-stream")) return null
        return when (URI(url).path.orEmpty().substringAfterLast('.').lowercase(Locale.ROOT)) {
            "mp3" -> "audio/mpeg"
            "m4a", "m4b" -> "audio/mp4"
            "ogg", "oga" -> "audio/ogg"
            "opus" -> "audio/opus"
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "3gp", "3gpp" -> "video/3gpp"
            else -> null
        }
    }

    fun isVideo(enclosure: RssEnclosure): Boolean = enclosure.mimeType.startsWith("video/")

    fun format(enclosure: RssEnclosure): MediaFormat = requireNotNull(MediaFormat.getFromMimeType(enclosure.mimeType))

    private val MIME_TYPES = setOf("audio/mpeg", "audio/mp4", "audio/ogg", "audio/opus", "audio/webm", "video/mp4", "video/webm", "video/3gpp")
}
