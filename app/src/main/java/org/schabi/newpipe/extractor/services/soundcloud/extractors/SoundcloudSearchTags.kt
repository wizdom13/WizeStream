/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.soundcloud.extractors

import com.grack.nanojson.JsonObject
import java.util.Locale

internal object SoundcloudSearchTags {
    private val token = Regex(""""([^"]+)"|([^"\s]+)""")

    @JvmStatic
    fun read(track: JsonObject): List<String> {
        val genre = track.getString("genre", "")
        val tags = token.findAll(track.getString("tag_list", "").take(4096)).map { it.groups[1]?.value ?: it.value }
        return (sequenceOf(genre) + tags).map { it.trim().removePrefix("#").trim() }
            .filter { it.length in 1..80 }.distinctBy { it.lowercase(Locale.ROOT) }.take(40).toList()
    }
}
