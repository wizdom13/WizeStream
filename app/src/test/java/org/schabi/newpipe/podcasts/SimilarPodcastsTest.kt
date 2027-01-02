package org.schabi.newpipe.podcasts

import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.extractor.services.rss.RssFeedParser

class SimilarPodcastsTest {
    @Test
    fun readsChannelAndNestedCategoriesWithoutEpisodeTags() {
        val xml = """<rss xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel><title>News</title>
            <itunes:category text="News"><itunes:category text="Daily News"/></itunes:category>
            <item><itunes:category text="Other"/></item></channel></rss>"""
        val feed = RssFeedParser.parse(xml.byteInputStream(), "https://example.org/feed")
        assertEquals(listOf("News", "Daily News"), feed.categories)
    }

    @Test
    fun excludesCurrentFeedDuplicatesUnrelatedCategoriesAndOtherMarkets() {
        fun row(id: Long, market: String, category: String) = PodcastDirectory.Entry(
            PodcastCatalog.Show(market, id, "feed$id", "show", "artist", null, emptySet()),
            setOf(category)
        )
        val rows = listOf(row(1, "LB", "news"), row(2, "LB", "news"), row(3, "US", "news"), row(4, "LB", "sports"))
        assertEquals(listOf("feed2"), SimilarPodcasts.matches("LB", "feed1", listOf("News"), rows + rows).map { it.feed })
    }
}
