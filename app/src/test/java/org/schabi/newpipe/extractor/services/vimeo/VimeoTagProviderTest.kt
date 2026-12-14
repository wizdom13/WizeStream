/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.vimeo

import com.grack.nanojson.JsonParser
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
import org.schabi.newpipe.extractor.plugin.TagCombination
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagQueryContext

class VimeoTagProviderTest {
    private val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)

    @Test
    fun lookupIsExplicitAndUsesProviderIdentity() {
        val requests = mutableListOf<String>()
        val provider = VimeoTagProvider(10, { true }) {
            requests.add(it)
            JsonParser.`object`().from("""{"uri":"/tags/science","name":"Science","tag":"science"}""")
        }
        assertTrue(provider.getTags(TagBrowseRequest(context, "", emptyMap()), null).entries.isEmpty())
        assertTrue(requests.isEmpty())
        val page = provider.getTags(TagBrowseRequest(context, "Science", emptyMap()), null)
        assertEquals("science", page.entries.single().id)
        assertEquals("Science", page.entries.single().label)
        assertNull(page.entries.single().contentCount)
        assertEquals(listOf("/tags/Science"), requests)
        assertThrows(ParsingException::class.java) {
            provider.getTags(TagBrowseRequest(context, "music", emptyMap()), null)
        }
    }

    @Test
    fun nativeContentUsesPublicRowsAndRequestOwnedContinuation() {
        val requests = mutableListOf<String>()
        val provider = VimeoTagProvider(10, { true }) { path ->
            requests.add(path)
            val body = if (path.contains("page=1&")) FIRST else SECOND
            JsonParser.`object`().from(body)
        }
        val request = TagContentRequest(context, listOf("science"), TagCombination.ANY, emptyList(), emptyMap(), 2)
        val first = provider.getTagContent(request, null)
        assertEquals(listOf("Public"), first.items.map { it.name })
        val cursor = requireNotNull(first.nextCursor)
        val second = provider.getTagContent(request, cursor)
        assertEquals(listOf("Next"), second.items.map { it.name })
        assertNull(second.nextCursor)
        assertThrows(IllegalStateException::class.java) { provider.getTagContent(request, cursor) }
        assertEquals(listOf("/tags/science/videos?page=1&per_page=2", "/tags/science/videos?page=2&per_page=2"), requests)
    }

    @Test
    fun refusesUnconfiguredAccessAndUnsafeTagPaths() {
        val provider = VimeoTagProvider(10, { false }) { error("Unexpected request") }
        assertFalse(provider.getTagCapabilities(context).supportsCatalog)
        assertThrows(IllegalStateException::class.java) {
            provider.getTags(TagBrowseRequest(context, "science", emptyMap()), null)
        }
        for (path in listOf("/tags/../videos", "/tags/%2e%2e", "/tags/a%2Fb/videos", "/tags/a/videos/123", "/tags/a?access_token=secret")) {
            assertThrows(ParsingException::class.java) { VimeoPublicApi.normalizedUrl(path) }
        }
        assertEquals("https://api.vimeo.com/tags/science", VimeoPublicApi.normalizedUrl("/tags/science"))
        assertEquals("https://api.vimeo.com/tags/science/videos?page=1&per_page=2", VimeoPublicApi.normalizedUrl("/tags/science/videos?page=1&per_page=2"))
    }

    companion object {
        private const val FIRST = """{"data":[{"uri":"/videos/123","link":"https://vimeo.com/123","name":"Public","privacy":{"view":"anybody"}},{"uri":"/videos/456","link":"https://vimeo.com/456","name":"Private","privacy":{"view":"nobody"}}],"paging":{"next":"/tags/science/videos?page=2&per_page=2"}}"""
        private const val SECOND = """{"data":[{"uri":"/videos/789","link":"https://vimeo.com/789","name":"Next","privacy":{"view":"anybody"}}],"paging":{"next":null}}"""
    }
}
