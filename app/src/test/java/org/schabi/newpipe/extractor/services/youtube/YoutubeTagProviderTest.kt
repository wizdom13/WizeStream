/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.youtube

import com.grack.nanojson.JsonObject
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

class YoutubeTagProviderTest {
    private val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)

    @Test
    fun explicitLookupRequiresProviderConfirmationAndNeverSeedsBlankCatalog() {
        val calls = mutableListOf<String>()
        val provider = YoutubeTagProvider(0, { true }) { tag, _ ->
            calls.add(tag)
            YoutubeTagProvider.parseHtml(FIXTURE)
        }
        assertTrue(provider.getTags(TagBrowseRequest(context, "", emptyMap()), null).entries.isEmpty())
        assertTrue(calls.isEmpty())
        val tags = provider.getTags(TagBrowseRequest(context, "#science", emptyMap()), null)
        assertEquals(listOf("Science"), tags.entries.map { it.id })
        assertEquals(listOf("#Science"), tags.entries.map { it.label })
        assertNull(tags.entries.single().contentCount)
        assertNull(tags.nextCursor)
        assertThrows(ParsingException::class.java) {
            provider.getTags(TagBrowseRequest(context, "different", emptyMap()), null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            provider.getTags(TagBrowseRequest(context, "two words", emptyMap()), null)
        }
        assertEquals(listOf("science", "different"), calls)
    }

    @Test
    fun followUsesOnlySelectedNativeHashtagGridAndBoundedLocalPages() {
        var calls = 0
        val provider = YoutubeTagProvider(0, { true }) { _, _ ->
            calls++
            YoutubeTagProvider.parseHtml(FIXTURE)
        }
        val request = TagContentRequest(context, listOf("Science"), TagCombination.ANY, emptyList(), emptyMap(), 1)
        val first = provider.getTagContent(request, null)
        assertEquals(listOf("Public one"), first.items.map { it.name })
        val cursor = requireNotNull(first.nextCursor)
        val second = provider.getTagContent(request, cursor)
        assertEquals(listOf("Public two"), second.items.map { it.name })
        assertNull(second.nextCursor)
        assertEquals(1, calls)
        assertThrows(IllegalStateException::class.java) { provider.getTagContent(request, cursor) }
        assertThrows(IllegalArgumentException::class.java) {
            provider.getTagContent(TagContentRequest(context, listOf("Science", "Music"), TagCombination.ANY, emptyList(), emptyMap()), null)
        }
    }

    @Test
    fun routeRetirementAndUnexpectedResponsesFailClosed() {
        var allowed = true
        var calls = 0
        val provider = YoutubeTagProvider(0, { allowed }) { _, _ ->
            calls++
            allowed = false
            YoutubeTagProvider.parseHtml(FIXTURE)
        }
        assertThrows(IllegalStateException::class.java) {
            provider.getTags(TagBrowseRequest(context, "Science", emptyMap()), null)
        }
        assertFalse(provider.getTagCapabilities(context).supportsCatalog)
        assertFalse(provider.getTagCapabilities(context).supportsTagContent)
        assertThrows(IllegalStateException::class.java) {
            provider.getTags(TagBrowseRequest(context, "Science", emptyMap()), null)
        }
        assertEquals(1, calls)
        assertThrows(ParsingException::class.java) { YoutubeTagProvider.parseHtml("<h1>Sign in</h1>") }
        assertThrows(ParsingException::class.java) { YoutubeTagProvider.confirmedTag(JsonObject(), "Science") }
        assertTrue(YoutubeTagProvider.matchesUrl("https://www.youtube.com/hashtag/Science", "science"))
        assertFalse(YoutubeTagProvider.matchesUrl("https://www.youtube.com/results?search_query=Science", "Science"))
        assertFalse(YoutubeTagProvider.matchesUrl("https://example.org/hashtag/Science", "Science"))
    }

    companion object {
        private const val FIXTURE = """
            <script>var ytInitialData = {
              "header":{"hashtagHeaderRenderer":{"hashtag":{"simpleText":"#Science"}}},
              "contents":{"twoColumnBrowseResultsRenderer":{"tabs":[
                {"tabRenderer":{"selected":true,"content":{"richGridRenderer":{"contents":[
                  {"richItemRenderer":{"content":{"videoRenderer":{"videoId":"abcdefghijk","title":{"simpleText":"Public one"}}}}},
                  {"richItemRenderer":{"content":{"videoRenderer":{"videoId":"lmnopqrstuv","title":{"simpleText":"Public two"}}}}},
                  {"richItemRenderer":{"content":{"videoRenderer":{"videoId":"members0001","title":{"simpleText":"Restricted"},"badges":[{"metadataBadgeRenderer":{"style":"BADGE_STYLE_TYPE_MEMBERS_ONLY"}}]}}}},
                  {"richSectionRenderer":{"content":{"videoRenderer":{"videoId":"recommend01","title":{"simpleText":"Unrelated"}}}}},
                  {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"unqualified"}}}}
                ]}}}},
                {"tabRenderer":{"selected":false,"content":{"richGridRenderer":{"contents":[
                  {"richItemRenderer":{"content":{"videoRenderer":{"videoId":"notactive01","title":{"simpleText":"Other tab"}}}}}
                ]}}}}
              ]}}
            };</script>
        """
    }
}
