/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class TagCatalogProviderTest {
    private val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)

    private fun invalid(block: () -> Unit) {
        try {
            block()
            fail("Expected invalid tag contract")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    fun pagesAreBoundedAndPreserveProviderIdsAndSpelling() {
        val source = MutableList(100) { TagCatalogEntry("tag-$it", "علوم $it", null) }
        val page = TagPage(source, "opaque:next")
        source.clear()
        assertEquals(100, page.entries.size)
        assertEquals("علوم 0", page.entries.first().label)
        assertNull(page.entries.first().contentCount)
        assertEquals("opaque:next", page.nextCursor)
        invalid { TagPage(List(101) { TagCatalogEntry("$it", "Tag $it", null) }, null) }
        invalid { TagPage(listOf(page.entries.first(), page.entries.first()), null) }
        invalid { TagPage(emptyList(), " ") }
        invalid { TagPage(emptyList(), "x".repeat(2049)) }
        invalid { TagCatalogEntry("x", "Tag", -1L) }
        invalid { TagCatalogEntry("", "Tag", null) }
        invalid { TagCatalogEntry("x", "bad\nlabel", null) }
    }

    @Test
    fun requestSnapshotsDoNotTrackMutableCallerCollections() {
        val ids = mutableListOf("science", "physics")
        val choices = mutableMapOf<String, List<String>>("category" to ids, "empty" to emptyList())
        val request = TagBrowseRequest(context, "فيزياء", choices)
        val content = TagContentRequest(context, ids, TagCombination.ALL, emptyList(), choices)
        ids.clear()
        choices.clear()
        assertEquals(mapOf("category" to listOf("science", "physics")), request.selections)
        assertEquals(listOf("science", "physics"), content.tagIds)
        assertEquals(100, request.pageSize)
        invalid { TagBrowseRequest(context, "x".repeat(129), emptyMap()) }
        invalid { TagBrowseRequest(context, "", emptyMap(), 101) }
        invalid { TagBrowseRequest(context, "", mapOf("category" to List(9) { "$it" })) }
        invalid { TagBrowseRequest(context, "", mapOf("category" to listOf("a", "a"))) }
    }

    @Test
    fun contentAndOptionRequestsRequireUnambiguousScope() {
        val browse = TagBrowseRequest(context, "", emptyMap())
        val content = TagContentRequest(context, listOf("a"), TagCombination.ANY, listOf("b"), emptyMap())
        assertEquals(TagCombination.ANY, content.combination)
        assertEquals("category", TagOptionsRequest(browse, null, "category", "").groupId)
        assertEquals(content, TagOptionsRequest(null, content, "category", "").contentRequest)
        invalid { TagContentRequest(context, emptyList(), TagCombination.ALL, emptyList(), emptyMap()) }
        invalid { TagContentRequest(context, listOf("a"), TagCombination.ALL, listOf("a"), emptyMap()) }
        invalid { TagOptionsRequest(null, null, "category", "") }
        invalid { TagOptionsRequest(browse, content, "category", "") }
    }

    @Test
    fun capabilitiesDistinguishLanguageCountryAndCatalogFromContent() {
        val options = mutableListOf(TagFilterOption("en", "English"))
        val group = TagFilterGroup("language", "Language", TagFilterKind.CONTENT_LANGUAGE, 2, true, options)
        val groups = mutableListOf(group)
        val capabilities = TagCapabilities(true, false, groups, emptyList(), emptySet(), false, false)
        options.clear()
        groups.clear()
        assertTrue(capabilities.supportsCatalog)
        assertFalse(capabilities.supportsTagContent)
        assertEquals(TagFilterKind.CONTENT_LANGUAGE, capabilities.catalogFilters.single().kind)
        assertEquals("en", group.options.single().id)
        invalid { TagCapabilities(false, false, listOf(group), emptyList(), emptySet(), false, false) }
        invalid { TagCapabilities(true, true, emptyList(), emptyList(), emptySet(), false, false) }
        invalid { TagCapabilities(true, false, emptyList(), emptyList(), emptySet(), true, false) }
        invalid { TagFilterGroup("x", "Filter", TagFilterKind.CATEGORY, 1, false, emptyList()) }
        invalid { TagOptionsPage(listOf(group.options.first(), group.options.first()), null) }
    }

    @Test
    fun mixedItemPageSnapshotsMembershipAndEnforcesBound() {
        val items = mutableListOf<org.schabi.newpipe.extractor.InfoItem>(
            StreamInfoItem(0, "https://example.invalid/video", "Video", StreamType.VIDEO_STREAM)
        )
        val page = TagContentPage(items, emptyList(), null)
        val item = items.single()
        items.clear()
        assertEquals(listOf(item), page.items)
        invalid { TagContentPage(List(101) { item }, emptyList(), null) }
    }

    @Test
    fun hostAdvertisesTheAdditiveTagCapability() {
        assertTrue(WizeStreamPluginApi.TAG_CATALOG in WizeStreamPluginApi.getSupportedCapabilities())
        assertEquals("tag-catalog", WizeStreamPluginApi.TAG_CATALOG)
    }
}
