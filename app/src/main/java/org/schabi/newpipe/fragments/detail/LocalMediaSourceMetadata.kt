/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import org.schabi.newpipe.download.OfflineSourceFields
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo

/** Bandcamp explicitly provides artist and genre; other services' uploaders/categories are not music tags. */
internal object LocalMediaSourceMetadata {
    fun withBandcampFallback(
        embedded: LocalMediaTechnicalMetadata,
        verifiedSource: StreamInfo?
    ): LocalMediaTechnicalMetadata {
        if (verifiedSource?.serviceId != ServiceList.Bandcamp.serviceId) return embedded
        return embedded.copy(
            artist = embedded.artist.ifBlank { OfflineSourceFields.normalize(verifiedSource.uploaderName).orEmpty() },
            genre = embedded.genre.ifBlank { OfflineSourceFields.normalize(verifiedSource.category).orEmpty() }
        )
    }
}
