// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.info_list.holder

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.services.soundcloud.extractors.SoundcloudCommentsInfoItemExtractor

class CommentPositionTest {
    private val url = "https://soundcloud.com/artist/track"

    @Test
    fun distinguishesBeginningFromMissingOrInvalidTime() {
        fun position(json: String) = SoundcloudCommentsInfoItemExtractor(JsonParser.`object`().from(json), url).streamPosition
        assertEquals(0, position("""{"timestamp":0}"""))
        assertEquals(103, position("""{"timestamp":103999}"""))
        for (value in listOf("{}", """{"timestamp":null}""", """{"timestamp":-1}""", """{"timestamp":"invalid"}""")) {
            assertEquals(CommentsInfoItem.NO_STREAM_POSITION, position(value))
        }
    }

    @Test
    fun seekRequiresMatchingProviderAndTrack() {
        val service = ServiceList.SoundCloud.serviceId
        val item = CommentsInfoItem(service, url, "Author")
        assertEquals(CommentsInfoItem.NO_STREAM_POSITION, item.streamPosition)
        assertTrue(CommentPosition.matches(item, service, "$url/"))
        assertFalse(CommentPosition.matches(item, service, "$url-other"))
        assertFalse(CommentPosition.matches(item, ServiceList.YouTube.serviceId, url))
    }
}
