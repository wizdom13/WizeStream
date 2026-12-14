/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.bitchute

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
import org.schabi.newpipe.extractor.plugin.TagQueryContext

class BitchuteTagProviderTest {
    private val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)

    @Test
    fun pagesUseProviderIdentitiesAndRetireStaleCursors() {
        val calls = mutableListOf<Pair<Int, Int>>()
        val values = listOf("Music", "arts", "Music", "gaming", "science")
        val provider = BitchuteTagProvider { offset, limit ->
            calls.add(offset to limit)
            page(values.drop(offset).take(limit))
        }
        val request = TagBrowseRequest(context, "", emptyMap(), 2)
        val first = provider.getTags(request, null)
        assertEquals(listOf("Music", "arts"), first.entries.map { it.id })
        assertTrue(first.entries.all { it.contentCount == null })
        val cursor = requireNotNull(first.nextCursor)
        val second = provider.getTags(request, cursor)
        assertEquals(listOf("gaming", "science"), second.entries.map { it.id })
        assertEquals(listOf(0 to 2, 2 to 2, 4 to 1), calls)
        assertThrows(IllegalStateException::class.java) { provider.getTags(request, cursor) }
        val third = provider.getTags(request, second.nextCursor)
        assertTrue(third.entries.isEmpty())
        assertNull(third.nextCursor)
    }

    @Test
    fun filteredEmptyPagesRemainNavigableWithinBoundedNetworkWork() {
        val calls = mutableListOf<Int>()
        val provider = BitchuteTagProvider { offset, limit ->
            calls.add(offset)
            val values = if (offset < 200) {
                List(limit) { "tag" + (offset + it) }
            } else {
                listOf("Science")
            }
            page(values)
        }
        val request = TagBrowseRequest(context, "SCIENCE", emptyMap())
        val first = provider.getTags(request, null)
        assertTrue(first.entries.isEmpty())
        assertEquals(listOf(0, 50, 100, 150), calls)
        val cursor = requireNotNull(first.nextCursor)
        assertThrows(IllegalStateException::class.java) {
            provider.getTags(TagBrowseRequest(context, "SCIENCE", emptyMap()), cursor)
        }
        val second = provider.getTags(request, cursor)
        assertEquals(listOf("Science"), second.entries.map { it.label })
        assertNull(second.nextCursor)
    }

    @Test
    fun rejectsUnexpectedSchemaAndDoesNotAdvertiseUnqualifiedContent() {
        val provider = BitchuteTagProvider { _, _ -> page(emptyList()) }
        val capabilities = provider.getTagCapabilities(context)
        assertTrue(capabilities.supportsCatalog)
        assertFalse(capabilities.supportsTagContent)
        assertFalse(capabilities.supportsRelatedTags)
        assertThrows(ParsingException::class.java) { BitchuteTagProvider.parse(JsonObject(), 2) }
        assertThrows(ParsingException::class.java) { BitchuteTagProvider.parse(page(listOf("nested/path")), 2) }
        assertThrows(ParsingException::class.java) { BitchuteTagProvider.parse(page(listOf("a", "b", "c")), 2) }
        assertThrows(IllegalArgumentException::class.java) {
            provider.getTags(TagBrowseRequest(context, "", mapOf("unsupported" to listOf("value"))), null)
        }
    }

    private fun page(values: List<String>): JsonObject {
        val tags = values.map { id ->
            JsonObject().apply {
                put("hashtag_id", id)
                put("hashtag_count", 99)
            }
        }
        return JsonObject().apply { put("hashtags", tags) }
    }
}
