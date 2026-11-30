/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException

class RssOpmlTest {
    @Test
    fun nestedOutlinesDeduplicateFeedsAndIgnoreUnsafeEntries() {
        val xml = """
            <opml version="2.0"><head><title>Subscriptions</title></head><body>
              <outline text="Category"><outline type="rss" text="Text title" title="Show &amp; friends" xmlUrl="HTTPS://EXAMPLE.org:443/feed.xml#ignored"/>
                <outline text="Nested"><outline xmlUrl="https://example.org/other?x=1&amp;y=2" text="Other"/></outline>
              </outline>
              <outline xmlUrl="https://example.org/feed.xml" title="Duplicate"/>
              <outline xmlUrl="file:///private/feed.xml"/><outline xmlUrl="https://user:secret@example.org/rss"/>
              <outline type="link" url="https://example.org/page" text="Article"/>
            </body></opml>
        """.trimIndent()
        assertEquals(
            listOf(RssSubscription("https://example.org/feed.xml", "Show & friends"), RssSubscription("https://example.org/other?x=1&y=2", "Other")),
            RssOpml.read(xml.byteInputStream())
        )
    }

    @Test
    fun exportRoundTripsXmlCharactersAndContainsOnlyPublicFeedUrls() {
        val subscriptions = listOf(RssSubscription("https://example.org/feed?token=a%2Fb&language=ar", "Arabic العربية & <music> \"today\""))
        val output = ByteArrayOutputStream()
        RssOpml.write(subscriptions, output)
        assertEquals(subscriptions, RssOpml.read(output.toByteArray().inputStream()))
        val text = output.toString("UTF-8")
        assertTrue(text.contains("type=\"rss\""))
        assertTrue(text.contains("&amp;"))
        assertTrue(!text.contains("podcasts.wizestream.invalid"))
    }

    @Test
    fun emptyExportRoundTripsAndMalformedOrNonOpmlFilesFail() {
        val output = ByteArrayOutputStream()
        RssOpml.write(emptyList(), output)
        assertTrue(RssOpml.read(output.toByteArray().inputStream()).isEmpty())
        assertThrows(ParsingException::class.java) { RssOpml.read("<rss><channel/></rss>".byteInputStream()) }
        assertThrows(ParsingException::class.java) { RssOpml.read("<opml><body>".byteInputStream()) }
    }

    @Test
    fun exportOmitsInvalidXmlCodePointsButPreservesEmojiAndNewlines() {
        val output = ByteArrayOutputStream()
        RssOpml.write(listOf(RssSubscription("https://example.org/feed", "Show\uFFFF\u0000\uD800 🎙\nSecond line")), output)
        assertEquals("Show 🎙\nSecond line", RssOpml.read(output.toByteArray().inputStream()).single().title)
    }

    @Test
    fun dtdAndUtf16EntityDocumentsCannotResolveExternalContent() {
        val xml = "<!DOCTYPE opml [<!ENTITY secret SYSTEM 'file:///does-not-exist'>]><opml><body><outline text='&secret;' xmlUrl='https://example.org/feed'/></body></opml>"
        assertThrows(ParsingException::class.java) { RssOpml.read(xml.byteInputStream()) }
        assertThrows(ParsingException::class.java) { RssOpml.read(xml.toByteArray(Charsets.UTF_16).inputStream()) }
    }

    @Test
    fun sizeAndFeedCountLimitsRejectTheWholeImport() {
        assertThrows(ParsingException::class.java) { RssOpml.read(("<opml><body><!--" + "x".repeat(RssLimits.OPML_BYTES) + "--></body></opml>").byteInputStream()) }
        val outlines = (0..RssLimits.OPML_SUBSCRIPTIONS).joinToString("") { "<outline xmlUrl='https://example.org/feed/$it'/>" }
        assertThrows(ParsingException::class.java) { RssOpml.read("<opml><body>$outlines</body></opml>".byteInputStream()) }
    }
}
