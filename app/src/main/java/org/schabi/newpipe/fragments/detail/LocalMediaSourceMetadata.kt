/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import org.schabi.newpipe.extractor.stream.ProviderMusicMetadata
import org.schabi.newpipe.extractor.stream.StreamInfo

/** Verified provider metadata fills gaps only; embedded file tags remain authoritative. */
internal object LocalMediaSourceMetadata {
    fun withProviderFallback(
        embedded: LocalMediaTechnicalMetadata,
        verifiedSource: StreamInfo?
    ): LocalMediaTechnicalMetadata {
        val music = verifiedSource?.let { ProviderMusicMetadata.forStream(it) } ?: return embedded
        return embedded.copy(
            artist = embedded.artist.ifBlank { music.artist.orEmpty() },
            album = embedded.album.ifBlank { music.album.orEmpty() },
            genre = embedded.genre.ifBlank { music.genre.orEmpty() }
        )
    }
}
