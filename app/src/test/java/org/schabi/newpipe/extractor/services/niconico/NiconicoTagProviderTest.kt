/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.niconico

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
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
import org.schabi.newpipe.extractor.plugin.TagOptionsRequest
import org.schabi.newpipe.extractor.plugin.TagQueryContext

class NiconicoTagProviderTest {
    private val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)

    @Test
    fun pagesPublishedTagsWithoutReadingVideoTagsOrRestrictedGroups() {
        val calls = mutableListOf<String>()
        val provider = NiconicoTagProvider { group ->
            calls.add(group)
            when (group) {
                "all" -> groups(group("music", "Music"), group("game", "Games"), group("adult", "Restricted", immoral = true))
                "music" -> tags(group, "音楽", "ambient", "音楽")
                "game" -> tags(group, "ambient", "ゲーム")
                else -> error("Unexpected group: " + group)
            }
        }
        val request = TagBrowseRequest(context, "", emptyMap(), 2)
        val first = provider.getTags(request, null)
        assertEquals(listOf("音楽", "ambient"), first.entries.map { it.id })
        assertTrue(first.entries.all { it.contentCount == null })
        assertEquals(listOf("all", "music"), calls)
        val cursor = requireNotNull(first.nextCursor)
        val second = provider.getTags(request, cursor)
        assertEquals(listOf("ゲーム"), second.entries.map { it.id })
        assertNull(second.nextCursor)
        assertEquals(listOf("all", "music", "game"), calls)
        assertThrows(IllegalStateException::class.java) { provider.getTags(request, cursor) }
    }

    @Test
    fun nativeCategoryOptionsAndCatalogQueryAreIndependent() {
        val provider = NiconicoTagProvider { key ->
            if (key == "all") {
                groups(group("music", "Music"), group("game", "Games"))
            } else {
                tags(key, "ambient", "Rock")
            }
        }
        val caps = provider.getTagCapabilities(context)
        assertTrue(caps.supportsCatalog)
        assertFalse(caps.supportsTagContent)
        assertFalse(caps.supportsRelatedTags)
        val request = TagBrowseRequest(context, "ROCK", mapOf("ranking-group" to listOf("music")))
        val option = TagOptionsRequest(request, null, "ranking-group", "mus")
        assertEquals(listOf("music"), provider.searchTagOptions(option, null).options.map { it.id })
        assertEquals(listOf("Rock"), provider.getTags(request, null).entries.map { it.label })
        assertThrows(IllegalArgumentException::class.java) {
            provider.getTags(TagBrowseRequest(context, "", mapOf("ranking-group" to listOf("missing"))), null)
        }
    }

    @Test
    fun boundedNetworkPagesMayBeEmptyWithoutBeingExhausted() {
        val calls = mutableListOf<String>()
        val provider = NiconicoTagProvider { key ->
            calls.add(key)
            if (key == "all") {
                groups(*(1..5).map { group("g" + it, "Group " + it) }.toTypedArray())
            } else {
                tags(key, if (key == "g5") "match" else "other")
            }
        }
        val request = TagBrowseRequest(context, "match", emptyMap())
        val first = provider.getTags(request, null)
        assertTrue(first.entries.isEmpty())
        assertEquals(5, calls.size) // group index plus four group pages
        val cursor = requireNotNull(first.nextCursor)
        assertThrows(IllegalStateException::class.java) {
            provider.getTags(TagBrowseRequest(context, "match", emptyMap()), cursor)
        }
        val second = provider.getTags(request, cursor)
        assertEquals(listOf("match"), second.entries.map { it.id })
        assertNull(second.nextCursor)
    }

    @Test
    fun invalidSchemaAndChangedGroupFailExplicitly() {
        assertThrows(ParsingException::class.java) { NiconicoTagProvider.parseGroups("<h1>Unavailable</h1>") }
        assertThrows(ParsingException::class.java) { NiconicoTagProvider.parseGroups(groups(group("adult", "Restricted", immoral = true))) }
        assertThrows(ParsingException::class.java) { NiconicoTagProvider.parseTags(tags("music", "ambient"), "game") }
        assertTrue(NiconicoTagProvider.isRankingUrl("https://www.nicovideo.jp/ranking/genre/music?term=24h", "music"))
        assertFalse(NiconicoTagProvider.isRankingUrl("https://example.org/ranking/genre/music?term=24h", "music"))
        assertFalse(NiconicoTagProvider.isRankingUrl("https://www.nicovideo.jp/ranking/genre/game?term=24h", "music"))
    }

    private fun group(key: String, label: String, immoral: Boolean = false): JsonObject = JsonObject().apply {
        put("featuredKey", key)
        put("label", label)
        put("isEnabled", true)
        put("isImmoral", immoral)
        put("isEnabledTrendTag", true)
    }

    private fun groups(vararg values: JsonObject): String {
        val response = JsonObject().apply {
            put("\$getTeibanRankingFeaturedKeys", operation("items", values.toList()))
        }
        return page(response)
    }

    private fun tags(group: String, vararg values: String): String {
        val video = JsonObject().apply {
            put("tags", listOf("not-a-published-tag"))
        }
        val ranking = JsonObject().apply {
            put("featuredKey", group)
            put("items", listOf(video))
        }
        val response = JsonObject().apply {
            put("\$getTeibanRanking", JsonObject().apply { put("data", ranking) })
            put("\$getTeibanRankingFeaturedKeyAndTrendTags", operation("trendTags", values.toList()))
        }
        return page(response)
    }

    private fun operation(key: String, value: List<*>): JsonObject = JsonObject().apply {
        put("data", JsonObject().apply { put(key, value) })
    }

    private fun page(response: JsonObject): String {
        val payload = JsonObject().apply {
            put("data", JsonObject().apply { put("response", response) })
        }
        return "<meta name='server-response' content='" + JsonWriter.string(payload) + "'>"
    }
}
