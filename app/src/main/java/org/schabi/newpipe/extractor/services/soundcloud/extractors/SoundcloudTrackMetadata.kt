/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.soundcloud.extractors

import com.grack.nanojson.JsonObject
import org.schabi.newpipe.extractor.stream.ProviderMusicMetadata

/** The track artist is independent of the uploader's profile identity. */
internal object SoundcloudTrackMetadata {
    @JvmStatic
    fun extract(track: JsonObject?): ProviderMusicMetadata? {
        if (track == null) return null
        val publisher = track["publisher_metadata"] as? JsonObject
        val artist = (track["metadata_artist"] as? String)?.takeIf { it.isNotBlank() }
            ?: publisher?.get("artist") as? String
        return ProviderMusicMetadata.of(
            publisher?.get("album_title") as? String,
            0,
            artist,
            track["genre"] as? String
        )
    }
}
