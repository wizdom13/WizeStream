package org.schabi.newpipe.podcasts

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrendingEpisodesTest {
    @Test
    fun chartRetainsRankAndRejectsWrongStorefrontWrongTypeAndDuplicates() {
        val row = """{"name":"Sample","url":"https://podcasts.apple.com/us/podcast/sample/id123?i=987","id":"987"}"""
        val feed = JsonParser.`object`().from("""{"feed":{"results":[$row,$row,{}]}}""")
        val result = PodcastCharts.parse("US", true, feed)
        assertEquals(1, result.size)
        assertEquals(987L, result.single().link.episodeId)
        assertTrue(PodcastCharts.parse("LB", true, feed).isEmpty())
        assertTrue(PodcastCharts.parse("US", false, feed).isEmpty())
    }
}
