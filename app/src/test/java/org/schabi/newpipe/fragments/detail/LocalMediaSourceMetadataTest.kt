/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo

class LocalMediaSourceMetadataTest {
    @Test
    fun bandcampFillsOnlyMissingEmbeddedArtistAndGenre() {
        val source = source(ServiceList.Bandcamp.serviceId)
        val embedded = LocalMediaTechnicalMetadata(artist = "Embedded artist", album = "Embedded album")
        val result = LocalMediaSourceMetadata.withBandcampFallback(embedded, source)
        assertEquals("Embedded artist", result.artist)
        assertEquals("Embedded album", result.album)
        assertEquals("Jazz", result.genre)
        assertEquals("Source artist", LocalMediaSourceMetadata.withBandcampFallback(LocalMediaTechnicalMetadata(), source).artist)
        assertEquals("Rock", LocalMediaSourceMetadata.withBandcampFallback(embedded.copy(genre = "Rock"), source).genre)
    }

    @Test
    fun unknownSourcesAndNonMusicCategoriesNeverBecomeMusicTags() {
        val embedded = LocalMediaTechnicalMetadata()
        assertSame(embedded, LocalMediaSourceMetadata.withBandcampFallback(embedded, null))
        assertSame(embedded, LocalMediaSourceMetadata.withBandcampFallback(embedded, source(ServiceList.YouTube.serviceId)))
    }

    private fun source(service: Int) = StreamInfo(service, "https://example.test/track", "track", "Title").apply {
        uploaderName = "Source artist"
        category = "Jazz"
    }
}
