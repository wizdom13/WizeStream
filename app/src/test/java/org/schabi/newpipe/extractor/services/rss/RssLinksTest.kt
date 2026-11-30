/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.StreamingService

class RssLinksTest {
    @Test
    fun explicitFeedEntryNormalizesHostAndDefaultPortButPreservesQuery() {
        val url = RssLinks.channelUrl(" HTTPS://Feeds.Example.org:443/shows/../podcast.xml?token=a%2Fb+z#section ")
        assertEquals("https://feeds.example.org/podcast.xml?token=a%2Fb+z", RssLinks.feedUrl(url))
        assertEquals(url, RssLinks.channelUrl(RssLinks.feedUrl(url)))
        assertTrue(RssLinks.isChannelUrl(url))
    }

    @Test
    fun episodeIdentityRetainsOpaqueGuidAndFeedScope() {
        val guid = "tag:example.org,2026:Épisode + A/B?x=1&y=2#part"
        val first = RssLinks.episodeUrl("https://feeds.example.org/one", guid)
        assertEquals(RssLinks.EpisodeTarget("https://feeds.example.org/one", guid), RssLinks.episodeTarget(first))
        assertNotEquals(first, RssLinks.episodeUrl("https://feeds.example.org/two", guid))
        assertNotEquals(first, RssLinks.episodeUrl("https://feeds.example.org/one", guid.lowercase()))
    }

    @Test
    fun serviceOnlyClaimsInternalPodcastIdentities() {
        val service = RssService(11)
        assertEquals(StreamingService.LinkType.NONE, service.getLinkTypeByUrl("https://feeds.example.org/show.rss"))
        assertEquals(StreamingService.LinkType.NONE, service.getLinkTypeByUrl("https://example.org/episode.mp3"))
        assertEquals(StreamingService.LinkType.CHANNEL, service.getLinkTypeByUrl(RssLinks.channelUrl("https://example.org/feed")))
        assertEquals(StreamingService.LinkType.STREAM, service.getLinkTypeByUrl(RssLinks.episodeUrl("https://example.org/feed", "episode")))
        assertFalse(RssLinks.isChannelUrl("https://podcasts.wizestream.invalid.attacker.example/feed?url=https%3A%2F%2Fexample.org"))
    }

    @Test
    fun invalidSchemesCredentialsAndAmbiguousInternalFieldsAreRejected() {
        for (url in listOf("file:///sdcard/feed.xml", "javascript:alert(1)", "ftp://example.org/feed", "https://user:password@example.org/rss", "https://example.org:99999/feed")) {
            assertThrows(IllegalArgumentException::class.java) { RssLinks.channelUrl(url) }
        }
        val channel = RssLinks.channelUrl("https://example.org/feed")
        assertFalse(RssLinks.isChannelUrl("$channel&url=https%3A%2F%2Fother.example%2F"))
        assertFalse(RssLinks.isChannelUrl("$channel#anything"))
        assertFalse(RssLinks.isEpisodeUrl("${RssLinks.episodeUrl("https://example.org/feed", "one")}&extra=yes"))
        assertThrows(IllegalArgumentException::class.java) { RssLinks.episodeUrl("https://example.org/feed", "x".repeat(RssLimits.ID_LENGTH + 1)) }
    }
}
