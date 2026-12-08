/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.bandcamp.extractors

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import org.jsoup.nodes.Document
import org.schabi.newpipe.extractor.stream.ProviderMusicMetadata

internal object BandcampTrackMetadata {
    @JvmStatic
    fun extract(tralbum: JsonObject?, document: Document?): ProviderMusicMetadata? {
        if (tralbum == null) return null
        val tracks = tralbum.getArray("trackinfo")
        if (tracks.size != 1) return null
        val album = document?.getElementsByAttribute("data-embed")?.asSequence()
            ?.take(16)
            ?.map { it.attr("data-embed") }
            ?.filter { it.length in 1..65536 }
            ?.mapNotNull { embed ->
                runCatching { JsonParser.`object`().from(embed)["album_title"] as? String }.getOrNull()
                    ?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
            }?.firstOrNull()
        val value = tracks.getObject(0)["track_num"]
        val track = when (value) {
            is Number -> value.toDouble().takeIf { it.isFinite() && it in 1.0..65535.0 && it % 1.0 == 0.0 }?.toInt()
            is String -> value.takeIf { it.length <= 5 && it.all(Char::isDigit) }?.toIntOrNull()
            else -> null
        } ?: 0
        val artist = tralbum["artist"] as? String
        val genre = document?.getElementsByClass("tralbum-tags")?.asSequence()
            ?.flatMap { it.getElementsByClass("tag").asSequence() }
            ?.firstOrNull()?.text()
        return ProviderMusicMetadata.of(album, track, artist, genre)
    }
}
