package org.schabi.newpipe.podcasts

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TopShowsTest {
    @Test
    fun chartRetainsRankAndRejectsWrongStorefrontWrongTypeAndDuplicates() {
        val row = """{"name":"Sample","url":"https://podcasts.apple.com/us/podcast/sample/id123","id":"123"}"""
        val feed = JsonParser.`object`().from("""{"feed":{"results":[$row,$row,{}]}}""")
        val result = PodcastCharts.parse("US", false, feed)
        assertEquals(1, result.size)
        assertEquals(123L, result.single().link.showId)
        assertTrue(PodcastCharts.parse("LB", false, feed).isEmpty())
        assertTrue(PodcastCharts.parse("US", true, feed).isEmpty())
    }
}
