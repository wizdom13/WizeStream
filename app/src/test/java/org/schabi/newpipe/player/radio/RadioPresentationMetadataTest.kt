/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.radio

import android.app.Application
import android.net.Uri
import androidx.media3.common.MediaMetadata
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueueItem

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RadioPresentationMetadataTest {
    @Test
    fun songArtistAlbumAndCoverArePresentationOnlyAndStationIdentityStaysIntact() {
        val station = station()
        val original = LocalMediaItemTag.of(station)
        val source = original.asMediaItem()
        val sourceMetadata = source.mediaMetadata
        val artwork = requireNotNull(RadioArtwork.read(RadioTestImages.png(), "image/png"))
        val track = RadioTrack("Song", "Artist", "Album", artwork)
        val presentation = RadioPresentationTag(original, track)
        val merged = RadioPresentationMetadata.merge(sourceMetadata, presentation, RadioNowPlaying(station, track))

        assertEquals("Song", presentation.title)
        assertEquals("Artist · Station", presentation.uploaderName)
        assertEquals("Album", presentation.albumTitle)
        assertEquals(original.serviceId, presentation.serviceId)
        assertEquals(original.streamUrl, presentation.streamUrl)
        assertEquals(original.streamType, presentation.streamType)
        assertEquals(original.thumbnailUrl, presentation.thumbnailUrl)
        assertEquals("Song", merged.title)
        assertEquals("Song", merged.displayTitle)
        assertEquals("Artist", merged.artist)
        assertEquals("Station", merged.description)
        assertEquals("Album", merged.albumTitle)
        assertNull(merged.durationMs)
        assertNull(merged.artworkUri)
        assertArrayEquals(artwork.bytes(), merged.artworkData)
        assertEquals(MediaMetadata.PICTURE_TYPE_FRONT_COVER, merged.artworkDataType)
        assertEquals("Station", station.title)
        assertEquals("Station details", station.uploader)
        assertEquals("https://streams.example/radio", station.url)
        assertSame(sourceMetadata, source.mediaMetadata)
        assertEquals("Station", source.mediaMetadata.title)
    }

    @Test
    fun absentOrClearedSongRestoresStationAndClearsStaleArtistAlbumDurationAndEmbeddedArtwork() {
        val station = station(details = null)
        val original = LocalMediaItemTag.of(station)
        val stale = MediaMetadata.Builder().setTitle("Old song").setDisplayTitle("Old song")
            .setArtist("Old artist").setAlbumArtist("Old album artist").setAlbumTitle("Old album")
            .setDurationMs(42_000L).setArtworkUri(Uri.parse("https://images.example/old-song.png"))
            .setArtworkData(RadioTestImages.png(), MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
        val fallback = RadioPresentationMetadata.merge(stale, RadioPresentationTag(original, null), RadioNowPlaying(station, null))
        assertEquals("Station", fallback.title)
        assertEquals("Station", fallback.displayTitle)
        assertEquals("Station", fallback.artist)
        assertEquals("Station", fallback.description)
        assertNull(fallback.albumTitle)
        assertNull(fallback.albumArtist)
        assertNull(fallback.durationMs)
        assertNull(fallback.artworkData)
        assertEquals(Uri.parse(requireNotNull(station.localThumbnailUrl)), fallback.artworkUri)

        val suppliedTitle = RadioTrack("New supplied title")
        val noGuessedArtist = RadioPresentationMetadata.merge(
            stale,
            RadioPresentationTag(original, suppliedTitle),
            RadioNowPlaying(station, suppliedTitle)
        )
        assertEquals("New supplied title", noGuessedArtist.title)
        assertEquals("Station", noGuessedArtist.artist)
        assertNull(noGuessedArtist.albumTitle)
        assertNull(noGuessedArtist.artworkData)
        assertEquals(fallback.artworkUri, noGuessedArtist.artworkUri)
    }

    @Test
    fun stationsWithoutLogosClearPreviousArtworkAndUnrelatedPlaybackKeepsItsMetadata() {
        val station = station(logo = null)
        val original = LocalMediaItemTag.of(station)
        val base = MediaMetadata.Builder().setTitle("Other title").setArtist("Other artist")
            .setArtworkUri(Uri.parse("https://images.example/previous.png"))
            .setArtworkData(RadioTestImages.png(), MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
        val cleared = RadioPresentationMetadata.merge(base, RadioPresentationTag(original, null), RadioNowPlaying(station, null))
        assertNull(cleared.artworkUri)
        assertNull(cleared.artworkData)
        assertSame(base, RadioPresentationMetadata.merge(base, null, null))

        val localItem = PlayQueueItem.localMedia("Local song", "content://media/1", 90, "Local artist", "Local album", null, "audio/mpeg", 1, false, null)
        val localTag = LocalMediaItemTag.of(localItem)
        val localBase = localTag.asMediaItem().mediaMetadata
        val local = RadioPresentationMetadata.merge(localBase, localTag, null)
        assertEquals("Local song", local.title)
        assertEquals("Local artist", local.artist)
        assertEquals("Local album", local.albumTitle)
        assertEquals(90_000L, local.durationMs)
    }

    @Test
    fun savedStationCoverIsFallbackWithoutPublishingPrivateFilePaths() {
        val station = station()
        val tag = LocalMediaItemTag.of(station)
        val base = tag.asMediaItem().mediaMetadata
        val saved = RadioTestImages.png()
        val noTrack = RadioNowPlaying(station, null)
        val fallback = RadioPresentationMetadata.merge(base, tag, noTrack, saved)
        assertArrayEquals(saved, fallback.artworkData)
        assertNull(fallback.artworkUri)
        val embedded = requireNotNull(RadioArtwork.read(saved, "image/png"))
        val playing = RadioNowPlaying(station, RadioTrack("Song", artwork = embedded))
        val override = RadioPresentationMetadata.merge(base, tag, playing, byteArrayOf(1, 2))
        assertArrayEquals(embedded.bytes(), override.artworkData)
        val disabled = RadioPresentationMetadata.merge(base, tag, noTrack, saved, false)
        assertNull(disabled.artworkData)
        assertNull(disabled.artworkUri)
    }

    private fun station(details: String? = "Station details", logo: String? = "https://images.example/station.png") = PlayQueueItem.radioStation("Station", "https://streams.example/radio", details, false, logo)
}
