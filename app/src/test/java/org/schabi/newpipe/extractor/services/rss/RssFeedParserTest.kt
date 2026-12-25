/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException

class RssFeedParserTest {
    private val feedUrl = "https://feeds.example.org/show.xml"

    @Test
    fun rssNamespacesMetadataAndMixedEnclosuresUseFinalResponseBase() {
        val feed = parse(
            """
            <rss version="2.0" xmlns:p="http://www.itunes.com/dtds/podcast-1.0.dtd" xmlns:content="http://purl.org/rss/1.0/modules/content/">
              <channel><title>Independent &amp; useful</title><description>Show description</description>
                <link>https://publisher.example.org/</link><p:author>Host</p:author><p:image href="../images/show.png"/><p:explicit>yes</p:explicit>
                <item><guid isPermaLink="false">opaque:episode+1/A</guid><title>Episode one</title>
                  <description>Short</description><content:encoded><![CDATA[<p>Full description &amp; links</p>]]></content:encoded>
                  <pubDate>Thu, 01 Jan 1970 00:00:00 GMT</pubDate><p:duration>1:02:03</p:duration>
                  <p:author>Guest</p:author><p:explicit>clean</p:explicit><p:image href="art/one.jpg"/>
                  <enclosure url="../audio/one.mp3?download=1&amp;track=a" type="Audio/MPEG; charset=binary" length="1234"/>
                  <enclosure url="https://cdn.example.org/one.mp4" type="video/mp4" length="4567"/>
                </item>
              </channel>
            </rss>
            """.trimIndent(),
            "https://cdn.example.org/shows/current/feed.xml"
        )
        assertEquals(feedUrl, feed.metadata.url)
        assertEquals("Independent & useful", feed.metadata.title)
        assertEquals("https://cdn.example.org/shows/images/show.png", feed.metadata.imageUrl)
        assertEquals("Host", feed.metadata.author)
        val episode = feed.episodes.single()
        assertEquals("opaque:episode+1/A", episode.id)
        assertEquals("<p>Full description &amp; links</p>", episode.description)
        assertEquals("1970-01-01T00:00Z", episode.publishedAt)
        assertEquals(3723L, episode.durationSeconds)
        assertEquals("Guest", episode.author)
        assertFalse(episode.explicit)
        assertEquals("https://cdn.example.org/shows/current/art/one.jpg", episode.imageUrl)
        assertEquals(listOf("audio/mpeg", "video/mp4"), episode.enclosures.map { it.mimeType })
        assertEquals("https://cdn.example.org/shows/audio/one.mp3?download=1&track=a", episode.enclosures.first().url)
        assertEquals(1234L, episode.enclosures.first().length)
    }

    @Test
    fun atomKeepsIdLiteralAndResolvesInheritedXmlBase() {
        val feed = parse(
            """
            <a:feed xmlns:a="http://www.w3.org/2005/Atom" xml:base="https://media.example.org/show/">
              <a:title type="html">A &lt;b&gt;podcast&lt;/b&gt;</a:title><a:subtitle>About &lt;literal&gt;</a:subtitle>
              <a:author><a:name>Presenter</a:name></a:author><a:logo>show.png</a:logo>
              <a:link rel="alternate" href="about"/>
              <a:entry xml:base="episodes/"><a:id>tag:example.org,2026:episode/A</a:id><a:title>Episode</a:title>
                <a:published>2026-11-30T10:00:00+02:00</a:published><a:updated>2026-12-01T10:00:00Z</a:updated>
                <a:content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml">Hello <b>world</b> today.</div></a:content>
                <a:link rel="alternate" href="one.html"/><a:link rel="enclosure" href="one.m4a" type="audio/mp4"/>
              </a:entry>
            </a:feed>
            """.trimIndent()
        )
        assertEquals("A podcast", feed.metadata.title)
        assertEquals("About &lt;literal&gt;", feed.metadata.description)
        assertEquals("Presenter", feed.metadata.author)
        assertEquals("https://media.example.org/show/about", feed.metadata.websiteUrl)
        val episode = feed.episodes.single()
        assertEquals("tag:example.org,2026:episode/A", episode.id)
        assertEquals("2026-11-30T10:00+02:00", episode.publishedAt)
        assertEquals("Hello world today.", episode.description)
        assertEquals("https://media.example.org/show/episodes/one.m4a", episode.enclosures.single().url)
        assertEquals("https://media.example.org/show/episodes/one.html", episode.linkUrl)
    }

    @Test
    fun repeatedGuidIsOneEpisodeAndMissingGuidUsesEnclosureWithoutInventedDates() {
        val feed = parse(
            rss(
                """
            <item><guid>stable</guid><title>First</title><pubDate>not a date</pubDate><enclosure url="one.mp3" type="audio/mpeg"/></item>
            <item><guid>stable</guid><title>Duplicate</title><enclosure url="changed.mp3" type="audio/mpeg"/></item>
            <item><title>No GUID</title><enclosure url="second.m4a" type="application/octet-stream"/></item>
            <item><title>Article only</title><link>https://example.org/article</link></item>
                """.trimIndent()
            )
        )
        assertEquals(listOf("First", "No GUID"), feed.episodes.map { it.title })
        assertNull(feed.episodes.first().publishedAt)
        assertEquals("https://feeds.example.org/second.m4a", feed.episodes.last().id)
        assertEquals(-1L, feed.episodes.last().durationSeconds)
        assertEquals("audio/mp4", feed.episodes.last().enclosures.single().mimeType)
    }

    @Test
    fun unsafeUrlsAndNonMediaOrManifestEnclosuresAreNotPlayableItems() {
        val entries = listOf(
            "file:///etc/passwd" to "audio/mpeg",
            "https://user:pass@example.org/audio.mp3" to "audio/mpeg",
            "https://example.org/page.mp3" to "text/html",
            "https://example.org/audio.m3u8" to "application/vnd.apple.mpegurl"
        ).joinToString("") { (url, mime) -> "<item><enclosure url=\"$url\" type=\"$mime\"/></item>" }
        assertTrue(parse(rss(entries)).episodes.isEmpty())
    }

    @Test
    fun dtdsMalformedDocumentsAndOversizedIdsAreRejected() {
        val entity = "<!DOCTYPE rss [<!ENTITY remote SYSTEM 'https://example.org/never-request'>]>" + rss("<item><title>&remote;</title></item>")
        assertThrows(ParsingException::class.java) { parse(entity) }
        assertThrows(ParsingException::class.java) { parse("<rss><channel>") }
        assertThrows(ParsingException::class.java) { parse("<html><title>Not a feed</title></html>") }
        assertThrows(ParsingException::class.java) {
            parse(rss("<item><guid>${"x".repeat(RssLimits.ID_LENGTH + 1)}</guid><enclosure url='a.mp3' type='audio/mpeg'/></item>"))
        }
    }

    @Test
    fun compressedFeedsUseDecodedSizeAndRejectOneByteOverWithoutReturningPartialResults() {
        val prefix = "<rss><channel><title>Show</title><item><enclosure url='one.mp3'/></item>"
        val suffix = "</channel></rss>"
        fun compressed(size: Int): GZIPInputStream {
            val bytes = ByteArrayOutputStream()
            GZIPOutputStream(bytes).use { out ->
                out.write(prefix.toByteArray())
                val block = ByteArray(8192) { 32 }
                val padding = size - prefix.length - suffix.length
                repeat(padding / block.size) { out.write(block) }
                out.write(block, 0, padding % block.size)
                out.write(suffix.toByteArray())
            }
            return GZIPInputStream(bytes.toByteArray().inputStream())
        }
        val limit = 20 * 1024 * 1024
        compressed(limit).use { assertEquals(1, RssFeedParser.parse(it, feedUrl).episodes.size) }
        compressed(limit + 1).use {
            val error = assertThrows(ParsingException::class.java) { RssFeedParser.parse(it, feedUrl) }
            assertTrue(error.message.orEmpty().contains(limit.toString()))
        }
    }

    @Test
    fun lateMetadataAndFirstOccurrenceWinEvenWhenItemsAreStreamed() {
        val xml = """
            <rss xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
                <item><guid>a</guid><enclosure url="first.mp3"/></item>
                <item><guid>a</guid><itunes:explicit>no</itunes:explicit><enclosure url="duplicate.mp3"/></item>
                <item><guid>b</guid><itunes:explicit>no</itunes:explicit><enclosure url="clean.mp3"/></item>
                <other><item><enclosure url="nested.mp3"/></item></other>
                <title>Late title</title><itunes:explicit>yes</itunes:explicit>
            </channel><channel><item><enclosure url="second.mp3"/></item></channel></rss>
        """.trimIndent()
        val entries = parse(xml).episodes
        assertEquals(listOf("a", "b"), entries.map { it.id })
        assertEquals(listOf(true, false), entries.map { it.explicit })
        assertEquals("Late title", entries.first().title)
        assertEquals("https://feeds.example.org/first.mp3", entries.first().enclosures.single().url)
        val atom = """<feed xmlns="http://www.w3.org/2005/Atom"><entry><link rel="enclosure" href="one.mp3"/></entry><title>Late Atom</title></feed>"""
        assertEquals("Late Atom", parse(atom).episodes.single().title)
    }

    @Test
    fun completedEntriesAreNotRetainedByTheChannel() {
        val entries = mutableListOf<String>()
        val xml = rss("<item><title>One</title></item><item><title>Two</title></item>")
        val root = RssXml.read(xml.byteInputStream(), RssLimits.DOCUMENT_BYTES) { entries.add(it.child("title")!!.value()) }
        assertEquals(listOf("One", "Two"), entries)
        assertEquals("Show", root.value())
        assertEquals(listOf("title"), root.child("channel")!!.children.map { it.name })
    }

    @Test
    fun depthNodeAndVariantLimitsFailInsteadOfReturningPartialFeeds() {
        assertThrows(ParsingException::class.java) { parse(rss("<x>".repeat(65) + "</x>".repeat(65))) }
        assertThrows(ParsingException::class.java) { parse(rss("<item/>".repeat(50001))) }
        val variants = (0..RssLimits.ENCLOSURES).joinToString("") { "<enclosure url='$it.mp3' type='audio/mpeg'/>" }
        assertThrows(ParsingException::class.java) { parse(rss("<item>$variants</item>")) }
    }

    @Test
    fun metadataLimitsDoNotChangeIdentifiersOrEnclosureUrls() {
        val feed = parse(rss("<item><title>${"t".repeat(3000)}</title><description>${"d".repeat(20000)}</description><guid>unchanged</guid><enclosure url='one.mp3' type='audio/mpeg'/></item>"))
        assertEquals(RssLimits.TITLE_LENGTH, feed.episodes.single().title.length)
        assertEquals(RssLimits.DESCRIPTION_LENGTH, feed.episodes.single().description.length)
        assertEquals("unchanged", feed.episodes.single().id)
    }

    @Test
    fun largeRssFeedsCountOnlyUniquePlayableEpisodes() {
        val entries = (0..1100).joinToString("") {
            "<item><guid>$it</guid><enclosure url='$it.mp3' type='audio/mpeg'/></item>"
        }
        val duplicateAndUnplayable = "<item><guid>0</guid><enclosure url='other.mp3' type='audio/mpeg'/></item>" +
            "<item/>".repeat(RssLimits.EPISODES + 1)
        val episodes = parse(rss(entries + duplicateAndUnplayable)).episodes
        assertEquals(1101, episodes.size)
        assertEquals("0", episodes.first().id)
        assertEquals("1100", episodes.last().id)
        assertEquals("https://feeds.example.org/0.mp3", episodes.first().enclosures.single().url)
    }

    @Test
    fun largeAtomFeedRetainsPublisherOrderAndOpaqueIds() {
        val entries = (0..1000).joinToString("") {
            "<entry><id>opaque:$it</id><link rel='enclosure' href='$it.mp3' type='audio/mpeg'/></entry>"
        }
        val feed = parse("<feed xmlns='http://www.w3.org/2005/Atom'><title>Show</title>$entries</feed>")
        assertEquals(1001, feed.episodes.size)
        assertEquals("opaque:0", feed.episodes.first().id)
        assertEquals("opaque:1000", feed.episodes.last().id)
    }

    @Test
    fun tooManyUniquePlayableEpisodesStillFailsExplicitly() {
        val entries = (0..RssLimits.EPISODES).joinToString("") {
            "<item><guid>$it</guid><enclosure url='$it.mp3' type='audio/mpeg'/></item>"
        }
        assertThrows(ParsingException::class.java) { parse(rss(entries)) }
    }

    private fun rss(entries: String): String = "<rss version='2.0'><channel><title>Show</title>$entries</channel></rss>"

    private fun parse(xml: String, responseUrl: String = feedUrl): RssFeed = RssFeedParser.parse(xml.byteInputStream(), feedUrl, responseUrl)
}
