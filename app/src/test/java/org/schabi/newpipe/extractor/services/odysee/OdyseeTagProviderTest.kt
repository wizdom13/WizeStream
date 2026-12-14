/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.odysee

import com.grack.nanojson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCombination
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagQueryContext

class OdyseeTagProviderTest {
    private val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)

    @Test
    fun publishedVocabularyIsPagedWithoutNetworkOrPersonalHistory() {
        val provider = OdyseeTagProvider(9) { _, _ -> error("Catalog must not issue a request") }
        val request = TagBrowseRequest(context, "", emptyMap())
        val entries = mutableListOf<String>()
        var cursor: String? = null
        do {
            val page = provider.getTags(request, cursor)
            assertTrue(page.entries.size <= request.pageSize)
            assertTrue(page.entries.all { it.contentCount == null })
            entries.addAll(page.entries.map { it.id })
            cursor = page.nextCursor
        } while (cursor != null)
        assertEquals(OdyseePublishedTags.known, entries)
        assertEquals(entries.distinct(), entries)
        assertTrue(entries.size > 100)
        assertFalse(entries.any { it in OdyseePublishedTags.excluded })
        val filtered = provider.getTags(TagBrowseRequest(context, "SCIENCE", emptyMap()), null)
        assertTrue(filtered.entries.any { it.id == "science" })
        assertTrue(filtered.entries.all { it.label.contains("science") })
    }

    @Test
    fun nativeSearchRejectsUnrelatedAndRestrictedClaimsAndUsesServiceIdentity() {
        var params: JsonObject? = null
        val provider = OdyseeTagProvider(9) { method, request ->
            assertEquals("claim_search", method)
            params = request
            response(fixture(listOf("science"), "1"), fixture(listOf("science fiction"), "2"), fixture(listOf("science", "c:unlisted"), "3"))
        }
        val request = TagContentRequest(context, listOf("science"), TagCombination.ANY, emptyList(), emptyMap())
        val page = provider.getTagContent(request, null)
        assertEquals(listOf("science"), params?.get("any_tags"))
        assertFalse(requireNotNull(params).has("text"))
        assertEquals("<=0", params?.getString("fee_amount"))
        assertEquals(1, page.items.size)
        assertEquals(9, page.items.single().serviceId)
        assertEquals("https://odysee.com/fixture:" + "1".repeat(40), page.items.single().url)
        assertNull(page.nextCursor)
        assertTrue(page.relatedTags.isEmpty())
    }

    @Test
    fun cursorIsBoundToItsRequestAndUnsupportedCombinationsFailClosed() {
        val provider = OdyseeTagProvider(9) { _, _ -> response(fixture(listOf("science"), "1")) }
        val request = TagContentRequest(context, listOf("science"), TagCombination.ANY, emptyList(), emptyMap(), 1)
        val first = provider.getTagContent(request, null)
        val cursor = requireNotNull(first.nextCursor)
        assertThrows(IllegalStateException::class.java) {
            provider.getTagContent(TagContentRequest(context, listOf("music"), TagCombination.ANY, emptyList(), emptyMap(), 1), cursor)
        }
        provider.getTagContent(request, cursor)
        assertThrows(IllegalStateException::class.java) { provider.getTagContent(request, cursor) }
        assertThrows(IllegalArgumentException::class.java) {
            provider.getTagContent(TagContentRequest(context, listOf("science"), TagCombination.ALL, emptyList(), emptyMap()), null)
        }
    }

    private fun response(vararg items: JsonObject) = JsonObject().apply {
        put("result", JsonObject().apply { put("items", items.toList()) })
    }

    private fun fixture(tags: List<String>, digit: String): JsonObject {
        val id = digit.repeat(40)
        return JsonObject().apply {
            put("claim_id", id)
            put("name", "fixture")
            put("value_type", "stream")
            put("permanent_url", "lbry://fixture#" + id)
            put(
                "value",
                JsonObject().apply {
                    put("title", "Fixture")
                    put("source", JsonObject())
                    put("stream_type", "video")
                    put("tags", tags)
                }
            )
        }
    }
}
