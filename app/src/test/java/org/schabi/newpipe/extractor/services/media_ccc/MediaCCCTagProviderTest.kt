/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.media_ccc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCombination
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagQueryContext

class MediaCCCTagProviderTest {
    private val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)

    @Test
    fun exactLookupRequiresMatchingProviderHeadingAndNonemptyNativeResults() {
        var calls = 0
        val provider = MediaCCCTagProvider(2) {
            calls++
            FIXTURE
        }
        assertTrue(provider.getTags(TagBrowseRequest(context, "", emptyMap()), null).entries.isEmpty())
        assertEquals(0, calls)
        val tags = provider.getTags(TagBrowseRequest(context, "science", emptyMap()), null)
        assertEquals("science", tags.entries.single().id)
        assertNull(tags.entries.single().contentCount)
        assertThrows(ParsingException::class.java) {
            provider.getTags(TagBrowseRequest(context, "different", emptyMap()), null)
        }
        val empty = MediaCCCTagProvider(2) { """<main class="container-fluid"><h1>Events for tag "science"</h1><div class="event-previews"></div></main>""" }
        assertTrue(empty.getTags(TagBrowseRequest(context, "science", emptyMap()), null).entries.isEmpty())
    }

    @Test
    fun nativeEventCardsOnlyAndBoundedSnapshotPaging() {
        var calls = 0
        val provider = MediaCCCTagProvider(2) {
            calls++
            FIXTURE
        }
        val request = TagContentRequest(context, listOf("science"), TagCombination.ANY, emptyList(), emptyMap(), 1)
        val first = provider.getTagContent(request, null)
        assertEquals(listOf("First"), first.items.map { it.name })
        val cursor = requireNotNull(first.nextCursor)
        val second = provider.getTagContent(request, cursor)
        assertEquals(listOf("Second"), second.items.map { it.name })
        assertEquals("https://media.ccc.de/v/second", second.items.single().url)
        assertNull(second.nextCursor)
        assertEquals(1, calls)
        assertThrows(IllegalStateException::class.java) { provider.getTagContent(request, cursor) }
        assertThrows(IllegalArgumentException::class.java) {
            provider.getTags(TagBrowseRequest(context, "../science", emptyMap()), null)
        }
    }

    companion object {
        private const val FIXTURE = """
            <main class="container-fluid">
              <h1>Events for tag "science"</h1>
              <a href="/v/unrelated">Navigation</a>
              <div class="event-previews">
                <div class="event-preview"><a class="thumbnail-link" href="/v/first"></a><div class="caption"><h3><a href="/v/first">First</a></h3></div></div>
                <div class="event-preview"><a class="thumbnail-link" href="/v/second"></a><div class="caption"><h3><a href="/v/second">Second</a></h3></div></div>
                <div class="event-preview"><a class="thumbnail-link" href="/v/first"></a><div class="caption"><h3><a href="/v/first">Duplicate</a></h3></div></div>
                <div class="event-preview"><a class="thumbnail-link" href="/v/a"></a><div class="caption"><h3><a href="/v/b">Mismatch</a></h3></div></div>
                <div class="event-preview"><a class="thumbnail-link" href="https://example.org/v/foreign"></a><div class="caption"><h3><a href="https://example.org/v/foreign">Foreign</a></h3></div></div>
              </div>
            </main>
        """
    }
}
