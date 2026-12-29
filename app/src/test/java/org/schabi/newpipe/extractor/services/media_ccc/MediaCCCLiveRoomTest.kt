// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.extractor.services.media_ccc

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.services.media_ccc.extractors.MediaCCCLiveStreamKioskExtractor

class MediaCCCLiveRoomTest {
    private fun room(json: String) = MediaCCCLiveStreamKioskExtractor(JsonObject(), "Main", JsonParser.`object`().from(json))

    @Test
    fun liveTalkAndBreakHaveUsableTitles() {
        assertEquals("Talk", room("""{"display":"Hall","talks":{"current":{"title":"Talk"}}}""").name)
        assertEquals("Hall", room("""{"display":"Hall","talks":{"current":null}}""").name)
        assertEquals("Hall", room("""{"display":"Hall","talks":{"current":{"title":"  "}}}""").name)
        assertEquals("Hall", room("""{"display":"Hall"}""").name)
        assertEquals("https://example.org/live", room("""{"link":"https://example.org/live"}""").name)
    }

    @Test
    fun cannotCollectRoomWithoutPlaybackLink() {
        assertThrows(ParsingException::class.java) { room("""{"display":"Hall"}""").url }
    }
}
