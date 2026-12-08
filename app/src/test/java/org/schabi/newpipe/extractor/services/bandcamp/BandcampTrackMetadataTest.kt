/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.bandcamp

import com.grack.nanojson.JsonParser
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.extractor.services.bandcamp.extractors.BandcampTrackMetadata

class BandcampTrackMetadataTest {
    @Test
    fun readsReleaseAndTrackOnlyFromProviderFields() {
        val tralbum = JsonParser.`object`().from("""{"artist":"Artist","trackinfo":[{"track_num":4}]}""")
        val doc = Jsoup.parse("""<div data-embed='{"album_title":"The release"}'></div>""")
        val data = requireNotNull(BandcampTrackMetadata.extract(tralbum, doc))
        assertEquals("The release", data.album)
        assertEquals(4, data.trackNumber)
        assertEquals("Artist", data.artist)
    }

    @Test
    fun rejectsInvalidTrackAndDoesNotGuessAlbum() {
        val tralbum = JsonParser.`object`().from("""{"artist":"Artist","trackinfo":[{"track_num":1.5}]}""")
        val doc = Jsoup.parse("<title>Song | Artist</title>")
        val music = requireNotNull(BandcampTrackMetadata.extract(tralbum, doc))
        assertEquals("Artist", music.artist)
        assertNull(music.album)
        assertEquals(0, music.trackNumber)
    }

    @Test
    fun findsExplicitAlbumAfterUnrelatedAndMalformedEmbeds() {
        val tralbum = JsonParser.`object`().from("""{"trackinfo":[{"track_num":3}]}""")
        val doc = Jsoup.parse(
            """<div data-embed='broken'></div><div data-embed='{"album_title":" "}'></div>
                <div data-embed='{"album_title":"Release"}'></div>"""
        )
        val data = requireNotNull(BandcampTrackMetadata.extract(tralbum, doc))
        assertEquals("Release", data.album)
        assertEquals(3, data.trackNumber)
    }

    @Test
    fun malformedEmbedDoesNotLoseAValidTrack() {
        val tralbum = JsonParser.`object`().from("""{"trackinfo":[{"track_num":9}]}""")
        val doc = Jsoup.parse("<div data-embed='broken'></div>")
        val data = requireNotNull(BandcampTrackMetadata.extract(tralbum, doc))
        assertNull(data.album)
        assertEquals(9, data.trackNumber)
    }
}
