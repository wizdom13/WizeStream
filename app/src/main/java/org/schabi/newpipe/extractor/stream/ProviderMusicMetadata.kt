/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.stream

import java.io.Serializable
import org.schabi.newpipe.extractor.ServiceList

/** Only explicitly supplied music fields; never infer albums or artists from a video title. */
class ProviderMusicMetadata private constructor(
    val album: String?,
    val trackNumber: Int,
    val artist: String?,
    val genre: String?
) : Serializable {
    companion object {
        private const val serialVersionUID = 1L
        private const val MAX_FIELD_CODE_POINTS = 256

        private fun normalize(value: String?): String? {
            val text = value?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val end = text.offsetByCodePoints(0, minOf(MAX_FIELD_CODE_POINTS, text.codePointCount(0, text.length)))
            return text.substring(0, end).takeUnless { it.any(Char::isISOControl) }
        }

        @JvmStatic
        @JvmOverloads
        fun of(album: String?, trackNumber: Int, artist: String? = null, genre: String? = null): ProviderMusicMetadata? {
            val name = normalize(album)
            val track = trackNumber.takeIf { it in 1..65535 } ?: 0
            val performer = normalize(artist)
            val style = normalize(genre)
            if (name == null && track == 0 && performer == null && style == null) return null
            return ProviderMusicMetadata(name, track, performer, style)
        }

        /** Older Bandcamp snapshots contain the provider's artist and genre in existing fields. */
        @JvmStatic
        fun forStream(info: StreamInfo): ProviderMusicMetadata? {
            val music = info.musicMetadata
            val bandcamp = info.serviceId == ServiceList.Bandcamp.serviceId
            val soundcloud = info.serviceId == ServiceList.SoundCloud.serviceId
            return of(
                music?.album,
                music?.trackNumber ?: 0,
                music?.artist ?: info.uploaderName.takeIf { bandcamp },
                music?.genre ?: info.category.takeIf { bandcamp || soundcloud }
            )
        }
    }
}

/** Optional capability: existing extractor and plugin subclasses need no changes. */
interface ProviderMusicMetadataSource {
    fun getMusicMetadata(): ProviderMusicMetadata?
}
