/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.bilibili

import com.grack.nanojson.JsonObject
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
import org.schabi.newpipe.extractor.plugin.TagQueryContext

class BilibiliTagProviderTest {
    private val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)

    @Test
    fun lookupUsesOnlyProviderConfirmedNumericIdentity() {
        val queries = mutableListOf<String>()
        val provider = BilibiliTagProvider { name ->
            queries.add(name)
            json("""{"code":0,"data":{"tag_id":987654321,"tag_name":"音乐","count":{"atten":50}}}""")
        }
        assertTrue(provider.getTags(TagBrowseRequest(context, "", emptyMap()), null).entries.isEmpty())
        assertTrue(queries.isEmpty())
        val page = provider.getTags(TagBrowseRequest(context, " 音乐 ", emptyMap()), null)
        assertEquals(listOf("音乐"), queries)
        assertEquals("987654321", page.entries.single().id)
        assertEquals("音乐", page.entries.single().label)
        assertNull(page.entries.single().contentCount)
        assertNull(page.nextCursor)
        assertTrue(provider.getTagCapabilities(context).supportsCatalog)
        assertFalse(provider.getTagCapabilities(context).supportsTagContent)
        assertFalse(provider.getTagCapabilities(context).supportsRelatedTags)
    }

    @Test
    fun unknownOrChangedProviderResponseIsNotAConfirmedTag() {
        val invalid = listOf(
            """{"code":-404,"data":null}""",
            """{"data":{"tag_id":1,"tag_name":"music"}}""",
            """{"code":"0","data":{"tag_id":1,"tag_name":"music"}}""",
            """{"code":0,"data":{"tag_id":0,"tag_name":"music"}}""",
            """{"code":0,"data":{"tag_id":1.5,"tag_name":"music"}}""",
            """{"code":0,"data":{"tag_id":1,"tag_name":"different"}}""",
            """{"code":0,"data":{}}"""
        )
        invalid.forEach { fixture ->
            assertThrows(ParsingException::class.java) { BilibiliTagProvider.parseTag(json(fixture), "music") }
        }
        val provider = BilibiliTagProvider { error("Unexpected provider request") }
        val request = TagBrowseRequest(context, "music", emptyMap())
        assertThrows(IllegalArgumentException::class.java) { provider.getTags(request, "not-a-real-cursor") }
        assertThrows(IllegalArgumentException::class.java) {
            provider.getTags(TagBrowseRequest(context, "music", mapOf("unknown" to listOf("value"))), null)
        }
    }

    @Test
    fun lookupEncodesUnicodeAndQueryDelimitersAsOneValue() {
        assertEquals("https://api.bilibili.com/x/tag/info?tag_name=%E9%9F%B3%E4%B9%90", BilibiliTagProvider.lookupUrl("音乐"))
        assertEquals("https://api.bilibili.com/x/tag/info?tag_name=a%26b%3Dc%23d", BilibiliTagProvider.lookupUrl("a&b=c#d"))
        assertThrows(IllegalArgumentException::class.java) { BilibiliTagProvider.lookupUrl("a\nb") }
    }

    private fun json(value: String): JsonObject = JsonParser.`object`().from(value)
}
