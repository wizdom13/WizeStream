/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.extractor.exceptions.ParsingException

/** Exercise the device SAX implementation, including Android 6's Expat lexical handler. */
@RunWith(AndroidJUnit4::class)
@SmallTest
class RssParserAndroidTest {
    @Test
    fun deviceXmlParserReadsRssAndAtomWithNamespacesAndRelativeEnclosures() {
        val rss = """
            <rss version="2.0" xmlns:p="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
              <title>Podcast</title><p:image href="show.jpg"/>
              <item><guid isPermaLink="false">id:one</guid><title>Audio</title><p:duration>1:30</p:duration>
                <enclosure url="one.mp3" type="audio/mpeg"/></item>
            </channel></rss>
        """.trimIndent()
        val parsed = RssFeedParser.parse(rss.byteInputStream(), "https://example.org/feed", "https://media.example.org/show/feed.xml")
        assertEquals(90L, parsed.episodes.single().durationSeconds)
        assertEquals("https://media.example.org/show/one.mp3", parsed.episodes.single().enclosures.single().url)
        val atom = """
            <feed xmlns="http://www.w3.org/2005/Atom" xml:base="https://media.example.org/video/">
              <title>Video podcast</title><entry><id>tag:example.org,2026:one</id><title>Video</title>
                <link rel="enclosure" href="one.mp4" type="video/mp4"/></entry>
            </feed>
        """.trimIndent()
        val video = RssFeedParser.parse(atom.byteInputStream(), "https://example.org/atom")
        assertEquals("https://media.example.org/video/one.mp4", video.episodes.single().enclosures.single().url)
    }

    @Test
    fun deviceXmlParserRoundTripsNestedOpmlAndEscapedMetadata() {
        val xml = "<opml version='2.0'><body><outline text='Group'><outline text='Show &amp; friends' xmlUrl='https://example.org/rss?a=1&amp;b=2'/></outline></body></opml>"
        val subscriptions = RssOpml.read(xml.byteInputStream())
        val output = ByteArrayOutputStream()
        RssOpml.write(subscriptions, output)
        assertEquals(subscriptions, RssOpml.read(output.toByteArray().inputStream()))
    }

    @Test
    fun deviceXmlParserRejectsDoctypesBeforeReadingExternalEntities() {
        val rss = "<!DOCTYPE rss [<!ENTITY external SYSTEM 'https://example.org/never-request'>]><rss><channel><title>&external;</title></channel></rss>"
        assertThrows(ParsingException::class.java) { RssFeedParser.parse(rss.byteInputStream(), "https://example.org/feed") }
        val opml = "<!DOCTYPE opml [<!ENTITY external SYSTEM 'file:///never-read'>]><opml><body><outline text='&external;' xmlUrl='https://example.org/feed'/></body></opml>"
        assertThrows(ParsingException::class.java) { RssOpml.read(opml.toByteArray(Charsets.UTF_16).inputStream()) }
    }
}
