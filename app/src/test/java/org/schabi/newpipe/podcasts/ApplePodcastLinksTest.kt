package org.schabi.newpipe.podcasts

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.services.rss.RssLinks

class ApplePodcastLinksTest {
    private val show = "https://podcasts.apple.com/lb/podcast/example/id123"
    private val link = requireNotNull(ApplePodcastLinks.parse("$show?i=1234567890123&l=en"))
    private val rows = PodcastCatalog.rows(
        JsonParser.`object`().from(
            """{"results":[
            {"kind":"podcast","collectionId":123,"trackName":"Show","feedUrl":"https://example.org/feed"},
            {"kind":"podcast-episode","collectionId":123,"trackId":1234567890123,"episodeGuid":"guid#2"}
            ]}"""
        )
    )

    @Test
    fun acceptsOnlyAppleShowAndUnambiguousEpisodeLinks() {
        assertEquals("LB", link.country)
        assertNull(ApplePodcastLinks.parse(show)?.episodeId)
        assertNull(ApplePodcastLinks.parse("$show?i=1&i=2"))
        assertNull(ApplePodcastLinks.parse("$show?i=bad"))
        assertNull(ApplePodcastLinks.parse(show.replace(".com/", ".com.example.org/")))
        assertNull(ApplePodcastLinks.parse(show.replace("https", "file")))
    }

    @Test
    fun requiresBothShowAndEpisodeIdentityBeforeUsingTheGuid() {
        val result = ApplePodcastLinks.match(link, rows)
        assertEquals("guid#2", RssLinks.episodeTarget(requireNotNull(result.episode)).episodeId)
        assertTrue(ApplePodcastLinks.match(link.copy(episodeId = 5), rows).fallback)
        rows.last()["collectionId"] = 124
        assertNull(ApplePodcastLinks.match(link, rows).episode)
    }
}
