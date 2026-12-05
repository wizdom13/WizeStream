/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.soundcloud.extractors

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SoundcloudTrackMetadataTest {
    @Test
    fun explicitArtistTakesPrecedenceOverPublisherAndUploader() {
        val track = JsonParser.`object`().from(
            """{"metadata_artist":"Performer","user":{"username":"Uploader"},"genre":"House","publisher_metadata":{"artist":"Publisher artist","album_title":"Release"}}"""
        )
        val music = requireNotNull(SoundcloudTrackMetadata.extract(track))
        assertEquals("Performer", music.artist)
        assertEquals("Release", music.album)
        assertEquals("House", music.genre)
        assertEquals(0, music.trackNumber)
    }

    @Test
    fun explicitPublisherFieldsAreUsedWithoutGuessingFromTitles() {
        val track = JsonParser.`object`().from(
            """{"title":"Song - Artist","publisher_metadata":{"artist":"Label credit","release_title":"Not necessarily an album"}}"""
        )
        val music = requireNotNull(SoundcloudTrackMetadata.extract(track))
        assertEquals("Label credit", music.artist)
        assertNull(music.album)
        val unknown = JsonParser.`object`().from("""{"user":{"username":"Uploader"},"title":"Title","publisher_metadata":"invalid"}""")
        assertNull(SoundcloudTrackMetadata.extract(unknown))
    }
}
