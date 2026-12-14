/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.bandcamp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagQueryContext

class BandcampTagProviderTest {
    private val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)

    @Test
    fun publishedMusicAndLocationTagsUseProviderSlugsAndNoInventedCounts() {
        val tags = BandcampTagProvider.parse(FIXTURE)
        assertEquals(listOf("electronic", "hip-hop-rap", "united-kingdom"), tags.map { it.second.id })
        assertEquals(listOf("Electronic", "Hip-hop/rap", "United Kingdom"), tags.map { it.second.label })
        assertTrue(tags.all { it.second.contentCount == null })
        assertEquals(listOf("music", "music", "location"), tags.map { it.first })
    }

    @Test
    fun paginationUsesOneSnapshotAndRejectsOldRequests() {
        var requests = 0
        val provider = BandcampTagProvider {
            requests++
            FIXTURE
        }
        val request = TagBrowseRequest(context, "", emptyMap(), 1)
        val first = provider.getTags(request, null)
        assertEquals("electronic", first.entries.single().id)
        val next = requireNotNull(first.nextCursor)
        val second = provider.getTags(request, next)
        assertEquals("hip-hop-rap", second.entries.single().id)
        assertThrows(IllegalStateException::class.java) { provider.getTags(request, next) }
        val third = provider.getTags(request, second.nextCursor)
        assertEquals("united-kingdom", third.entries.single().id)
        assertNull(third.nextCursor)
        assertEquals(1, requests)
        val refreshed = provider.getTags(request, null)
        assertEquals(2, requests)
        assertThrows(IllegalStateException::class.java) { provider.getTags(request, next) }
        assertTrue(refreshed.nextCursor != next)
    }

    @Test
    fun catalogQueryAndLocationFacetFilterOnlyProviderTags() {
        val provider = BandcampTagProvider { FIXTURE }
        val caps = provider.getTagCapabilities(context)
        assertTrue(caps.supportsCatalog)
        assertFalse(caps.supportsTagContent)
        assertFalse(caps.supportsRelatedTags)
        val request = TagBrowseRequest(context, "KING", mapOf("tag-kind" to listOf("location")))
        assertEquals(listOf("united-kingdom"), provider.getTags(request, null).entries.map { it.id })
        val noMatch = TagBrowseRequest(context, "unknown", emptyMap())
        assertTrue(provider.getTags(noMatch, null).entries.isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            provider.getTags(TagBrowseRequest(context, "", mapOf("unsupported" to listOf("value"))), null)
        }
    }

    @Test
    fun challengeOrUnrelatedLinksAreNotAnEmptySuccessfulCatalog() {
        assertThrows(ParsingException::class.java) { BandcampTagProvider.parse("<h1>Client Challenge</h1>") }
        assertThrows(ParsingException::class.java) {
            BandcampTagProvider.parse("<h1>Tags</h1><a href='https://example.org/discover/music'>Music</a>")
        }
    }

    companion object {
        private const val FIXTURE = """
            <a href="/discover/not-a-catalog-tag">Navigation</a>
            <h1>Tags</h1>
            <a href="/discover/electronic">Electronic</a>
            <a href="https://bandcamp.com/discover/hip-hop-rap">Hip-hop/rap</a>
            <a href="/discover/electronic">Duplicate</a>
            <a href="https://example.org/discover/foreign">Foreign</a>
            <a href="/discover/nested/path">Nested</a>
            <a href="/discover/a%2Fb">Encoded slash</a>
            <a href="/discover/query?x=1">Query</a>
            <h2>Locations</h2>
            <a href="/discover/united-kingdom">United Kingdom</a>
            <h2>Footer</h2>
            <a href="/discover/not-a-catalog-tag">Footer link</a>
        """
    }
}
