/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.radio

import android.app.Application
import android.graphics.BitmapFactory
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.MetadataInputBuffer
import androidx.media3.extractor.metadata.flac.PictureFrame
import androidx.media3.extractor.metadata.icy.IcyDecoder
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.ApicFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RadioNowPlayingParserTest {
    @Test
    fun explicitId3AndVorbisFieldsPreserveUnicodeAndCleanBoundedText() {
        val expected = RadioTrack("فيروز Song", "Artist", "Album")
        val id3 = Metadata(text("TIT2", "  فيروز\nSong  "), text("TPE1", "Artist"), text("TALB", "Album"))
        val vorbis = Metadata(VorbisComment("title", "  فيروز\nSong  "), VorbisComment("Artist", "Artist"), VorbisComment("ALBUM", "Album"))
        for (metadata in listOf(id3, vorbis)) {
            assertEquals(expected, requireNotNull(RadioNowPlayingParser.read(metadata)).apply(null))
        }
        val bounded = requireNotNull(RadioNowPlayingParser.read(Metadata(text("TIT2", "x".repeat(2_000)))))
        assertEquals(1_024, requireNotNull(bounded.apply(null)).title.length)
    }

    @Test
    fun icyTitleIsShownAsSuppliedWithoutGuessingAnArtistOrFetchingItsUrl() {
        val metadata = Metadata(IcyInfo(byteArrayOf(), " Artist - A - B ", "https://station.example/track"))
        val update = requireNotNull(RadioNowPlayingParser.read(metadata))
        assertEquals(RadioTrack("Artist - A - B"), update.apply(null))
        assertFalse(update.hasArtist)
        assertFalse(update.hasAlbum)
        assertFalse(update.hasArtwork)
        assertEquals("Artist - A - B", requireNotNull(update.apply(null)).searchText)
    }

    @Test
    fun actualIcyDecoderDistinguishesAUrlOnlyBlockFromAnExplicitTitleClear() {
        fun decode(raw: String): Metadata {
            val buffer = MetadataInputBuffer().apply { data = ByteBuffer.wrap(raw.toByteArray()) }
            return requireNotNull(IcyDecoder().decode(buffer))
        }
        val urlOnly = decode("StreamUrl='https://station.example/listen';")
        assertNull((urlOnly[0] as IcyInfo).title)
        assertNull(RadioNowPlayingParser.read(urlOnly))
        val explicitlyEmpty = decode("StreamTitle='';StreamUrl='https://station.example/listen';")
        assertEquals("", (explicitlyEmpty[0] as IcyInfo).title)
        val clear = requireNotNull(RadioNowPlayingParser.read(explicitlyEmpty))
        assertTrue(clear.hasTitle)
        assertNull(clear.apply(RadioTrack("Current song", "Artist")))
    }

    @Test
    fun emptyTitleClearsAllTrackFieldsAndNonTitlePacketsCannotResurrectIt() {
        val previous = RadioTrack("Old song", "Old artist", "Old album")
        for (entry in listOf(IcyInfo(byteArrayOf(), " \n ", null), text("TIT2", ""), VorbisComment("TITLE", ""))) {
            val cleared = requireNotNull(RadioNowPlayingParser.read(Metadata(entry))).apply(previous)
            assertNull(cleared)
            val artistOnly = requireNotNull(RadioNowPlayingParser.read(Metadata(text("TPE1", "Late artist"))))
            assertNull(artistOnly.apply(cleared))
            val albumOnly = requireNotNull(RadioNowPlayingParser.read(Metadata(VorbisComment("ALBUM", "Late album"))))
            assertNull(albumOnly.apply(cleared))
        }
    }

    @Test
    fun partialUpdatesKeepOnlyTheCurrentSongsFieldsAndNewTitlesResetUnspecifiedFields() {
        val old = RadioTrack("First", "Artist", "Album")
        val sameTitle = requireNotNull(RadioNowPlayingParser.read(Metadata(text("TIT2", "First"))))
        assertEquals(old, sameTitle.apply(old))
        val newTitle = requireNotNull(RadioNowPlayingParser.read(Metadata(text("TIT2", "Second"))))
        assertEquals(RadioTrack("Second"), newTitle.apply(old))
        val newArtist = requireNotNull(RadioNowPlayingParser.read(Metadata(text("TPE1", "Performer"))))
        assertEquals(RadioTrack("First", "Performer", "Album"), newArtist.apply(old))
        val clearArtist = requireNotNull(RadioNowPlayingParser.read(Metadata(text("TPE1", ""))))
        assertEquals(RadioTrack("First", null, "Album"), clearArtist.apply(old))
        assertNull(RadioNowPlayingParser.read(Metadata()))
        assertNull(RadioNowPlayingParser.read(Metadata(text("TSSE", "Encoder"))))
    }

    @Test
    fun apicAndFlacImagesAreValidatedAndRetainedAsImmutableBytes() {
        val original = RadioTestImages.png()
        val normalized = requireNotNull(RadioArtwork.read(original, "image/png")).bytes()
        val frames = listOf(
            ApicFrame("image/png", "Front", MediaMetadata.PICTURE_TYPE_FRONT_COVER, original),
            PictureFrame(MediaMetadata.PICTURE_TYPE_FRONT_COVER, "image/png", "Front", 2, 2, 32, 0, original)
        )
        for (frame in frames) {
            val update = requireNotNull(RadioNowPlayingParser.read(Metadata(frame)))
            assertTrue(update.hasArtwork)
            val artwork = requireNotNull(update.artwork)
            assertEquals("image/png", artwork.mimeType)
            assertArrayEquals(normalized, artwork.bytes())
            val returned = artwork.bytes()
            returned.fill(0)
            assertArrayEquals(normalized, artwork.bytes())
            assertNull(update.apply(null))
        }
        val input = original.copyOf()
        val artwork = requireNotNull(RadioArtwork.read(input, "IMAGE/PNG"))
        input.fill(0)
        assertArrayEquals(normalized, artwork.bytes())
        assertEquals(RadioArtwork.read(original, ""), artwork)
    }

    @Test
    fun validArtworkIsDownsampledAndNormalizedBeforeItCanReachControllers() {
        for ((encoded, mime) in listOf(RadioTestImages.png(2048, 1024) to "image/png", RadioTestImages.jpeg(1024, 512) to "image/jpg")) {
            val artwork = requireNotNull(RadioArtwork.read(encoded, mime))
            assertEquals("image/png", artwork.mimeType)
            val bytes = artwork.bytes()
            assertTrue(bytes.size <= RadioArtwork.MAX_BYTES)
            val decoded = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            try {
                assertEquals(512, decoded.width)
                assertEquals(256, decoded.height)
            } finally {
                decoded.recycle()
            }
        }
        val compressedNoise = RadioTestImages.jpeg(512, 512, noise = true)
        assertTrue(compressedNoise.size <= RadioArtwork.MAX_BYTES)
        // The input fits the limit, but its decoded pixels cannot be re-encoded within it.
        assertNull(RadioArtwork.read(compressedNoise, "image/jpeg"))
    }

    @Test
    fun aValidImageHeaderCannotPublishCorruptPixelData() {
        val corrupted = RadioTestImages.corruptPngPixels(RadioTestImages.png())
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(corrupted, 0, corrupted.size, bounds)
        assertEquals(2, bounds.outWidth)
        assertEquals(2, bounds.outHeight)
        assertEquals("image/png", bounds.outMimeType)
        assertNull(RadioArtwork.read(corrupted, "image/png"))
    }

    @Test
    fun invalidOversizedAndMisdeclaredArtworkIsRejectedAndClearsAnExistingCover() {
        val png = RadioTestImages.png()
        assertNull(RadioArtwork.read(byteArrayOf(), "image/png"))
        assertNull(RadioArtwork.read(png.copyOf(8), "image/png"))
        assertNull(RadioArtwork.read(png.copyOf(RadioArtwork.MAX_BYTES + 1), "image/png"))
        assertNull(RadioArtwork.read(png, "image/jpeg"))
        assertNull(RadioArtwork.read("https://images.example/cover.png".toByteArray(), "image/png"))
        assertNull(RadioArtwork.read(RadioTestImages.png(2049, 1), "image/png"))
        assertNull(RadioArtwork.read(RadioTestImages.png(1, 2049), "image/png"))
        val previous = RadioTrack("Song", artwork = requireNotNull(RadioArtwork.read(png, "image/png")))
        val update = requireNotNull(RadioNowPlayingParser.read(Metadata(ApicFrame("image/png", null, 3, png.copyOf(8)))))
        assertTrue(update.hasArtwork)
        assertEquals(RadioTrack("Song"), update.apply(previous))
    }

    private fun text(id: String, value: String) = TextInformationFrame(id, null, listOf(value))
}
