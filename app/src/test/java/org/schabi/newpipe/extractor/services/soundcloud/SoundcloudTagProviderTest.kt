/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.soundcloud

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

class SoundcloudTagProviderTest {
    private val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)

    @Test
    fun onlyExplicitPublishedGenreLinksAreCatalogEntries() {
        val entries = SoundcloudTagProvider.parse(FIXTURE)
        assertEquals(listOf("trap", "hip-hop", "pop", "electronic"), entries.map { it.id })
        assertEquals(listOf("Trap", "Hip Hop", "Pop", "Electronic"), entries.map { it.label })
        assertTrue(entries.all { it.contentCount == null })
    }

    @Test
    fun continuationUsesOneSnapshotAndRejectsRetiredRequests() {
        var requests = 0
        val provider = SoundcloudTagProvider {
            requests++
            FIXTURE
        }
        val request = TagBrowseRequest(context, "", emptyMap(), 2)
        val first = provider.getTags(request, null)
        assertEquals(listOf("trap", "hip-hop"), first.entries.map { it.id })
        val cursor = requireNotNull(first.nextCursor)
        assertThrows(IllegalStateException::class.java) {
            provider.getTags(TagBrowseRequest(context, "", emptyMap(), 2), cursor)
        }
        val second = provider.getTags(request, cursor)
        assertEquals(listOf("pop", "electronic"), second.entries.map { it.id })
        assertNull(second.nextCursor)
        assertEquals(1, requests)
        val refreshed = provider.getTags(request, null)
        assertEquals(2, requests)
        assertTrue(cursor != refreshed.nextCursor)
        assertThrows(IllegalStateException::class.java) { provider.getTags(request, cursor) }
    }

    @Test
    fun searchesPublishedLabelsWithoutInventingNativeContentOrFacets() {
        val provider = SoundcloudTagProvider { FIXTURE }
        val caps = provider.getTagCapabilities(context)
        assertTrue(caps.supportsCatalog)
        assertFalse(caps.supportsTagContent)
        assertFalse(caps.supportsRelatedTags)
        assertTrue(caps.catalogFilters.isEmpty())
        val request = TagBrowseRequest(context, "HIP", emptyMap())
        assertEquals(listOf("hip-hop"), provider.getTags(request, null).entries.map { it.id })
        assertThrows(IllegalArgumentException::class.java) {
            provider.getTags(TagBrowseRequest(context, "", mapOf("unknown" to listOf("value"))), null)
        }
    }

    @Test
    fun javascriptShellAndForeignCatalogOriginsFailClosed() {
        assertThrows(ParsingException::class.java) {
            SoundcloudTagProvider.parse("<h1>JavaScript is disabled</h1>")
        }
        assertThrows(ParsingException::class.java) {
            SoundcloudTagProvider.parse("<h2>Trending by genre</h2><a href='https://example.org/discover/sets/trending-by-genre:trap'>Trap</a>")
        }
        assertTrue(SoundcloudTagProvider.isCatalogUrl("https://soundcloud.com/discover?lang=en"))
        assertFalse(SoundcloudTagProvider.isCatalogUrl("https://soundcloud.com/sign-in"))
        assertFalse(SoundcloudTagProvider.isCatalogUrl("https://example.org/discover?lang=en"))
        assertFalse(SoundcloudTagProvider.isCatalogUrl("https://soundcloud.com/discover?secret_token=private"))
    }

    companion object {
        private const val FIXTURE = """
            <h2>Curated by SoundCloud</h2>
            <a href="/discover/sets/trending-by-genre:unrelated">Not a catalog tag</a>
            <h2>Trending by genre</h2>
            <a href="/discover/sets/trending-by-genre:trap">Trap</a>
            <a href="/discover/sets/trending-by-genre:all-genres">All Genres</a>
            <h3>Genres</h3>
            <a href="https://soundcloud.com/discover/sets/trending-by-genre:hip-hop">Hip Hop</a>
            <a href="/discover/sets/trending-by-genre:pop">Pop</a>
            <a href="/discover/sets/trending-by-genre:electronic">Electronic</a>
            <a href="/discover/sets/trending-by-genre:trap">Duplicate</a>
            <a href="/artist/track">Video or track metadata</a>
            <a href="/discover/sets/trending-by-genre:bad/path">Nested</a>
            <a href="/discover/sets/trending-by-genre:bad%2Fpath">Encoded</a>
            <a href="/discover/sets/trending-by-genre:private?secret_token=x">Private</a>
            <a href="https://example.org/discover/sets/trending-by-genre:foreign">Foreign</a>
            <h2>Other sections</h2>
            <a href="/discover/sets/trending-by-genre:outside">Outside</a>
        """
    }
}
