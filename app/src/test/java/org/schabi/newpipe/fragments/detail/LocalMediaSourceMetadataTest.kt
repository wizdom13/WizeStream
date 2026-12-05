/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.ProviderMusicMetadata
import org.schabi.newpipe.extractor.stream.StreamInfo

class LocalMediaSourceMetadataTest {
    @Test
    fun bandcampFillsOnlyMissingEmbeddedArtistAndGenre() {
        val source = source(ServiceList.Bandcamp.serviceId).apply {
            musicMetadata = ProviderMusicMetadata.of("Source album", 4)
        }
        val embedded = LocalMediaTechnicalMetadata(artist = "Embedded artist", album = "Embedded album")
        val result = LocalMediaSourceMetadata.withProviderFallback(embedded, source)
        assertEquals("Embedded artist", result.artist)
        assertEquals("Embedded album", result.album)
        assertEquals("Source album", LocalMediaSourceMetadata.withProviderFallback(LocalMediaTechnicalMetadata(), source).album)
        assertEquals("Jazz", result.genre)
        assertEquals("Source artist", LocalMediaSourceMetadata.withProviderFallback(LocalMediaTechnicalMetadata(), source).artist)
        assertEquals("Rock", LocalMediaSourceMetadata.withProviderFallback(embedded.copy(genre = "Rock"), source).genre)
    }

    @Test
    fun explicitSoundcloudAndPluginMusicFieldsFillOnlyMissingTags() {
        val source = source(ServiceList.SoundCloud.serviceId).apply {
            musicMetadata = ProviderMusicMetadata.of("Release", 0, "Performer", "House")
        }
        val embedded = LocalMediaTechnicalMetadata(artist = "Embedded")
        val resolved = LocalMediaSourceMetadata.withProviderFallback(embedded, source)
        assertEquals("Embedded", resolved.artist)
        assertEquals("Release", resolved.album)
        assertEquals("House", resolved.genre)
        assertEquals("Performer", LocalMediaSourceMetadata.withProviderFallback(LocalMediaTechnicalMetadata(), source).artist)

        val plugin = source(1000).apply {
            musicMetadata = ProviderMusicMetadata.of("Plugin release", 2, "Plugin artist")
        }
        assertEquals("Plugin release", LocalMediaSourceMetadata.withProviderFallback(LocalMediaTechnicalMetadata(), plugin).album)
        assertEquals("", LocalMediaSourceMetadata.withProviderFallback(LocalMediaTechnicalMetadata(), plugin).genre)
    }

    @Test
    fun unknownSourcesAndNonMusicCategoriesNeverBecomeMusicTags() {
        val embedded = LocalMediaTechnicalMetadata()
        assertSame(embedded, LocalMediaSourceMetadata.withProviderFallback(embedded, null))
        assertSame(embedded, LocalMediaSourceMetadata.withProviderFallback(embedded, source(ServiceList.YouTube.serviceId)))
    }

    private fun source(service: Int) = StreamInfo(service, "https://example.test/track", "track", "Title").apply {
        uploaderName = "Source artist"
        category = "Jazz"
    }
}
