/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCapabilities
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry
import org.schabi.newpipe.extractor.plugin.TagCatalogProvider
import org.schabi.newpipe.extractor.plugin.TagContentPage
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagOptionsPage
import org.schabi.newpipe.extractor.plugin.TagOptionsRequest
import org.schabi.newpipe.extractor.plugin.TagPage
import org.schabi.newpipe.extractor.plugin.TagQueryContext

class NativeTagCatalogCapabilitiesTest {
    private val request = TagBrowseRequest(
        TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT),
        "",
        emptyMap()
    )

    @Test
    fun catalogReturnsTheCapabilitySnapshotUsedForEachPage() {
        val provider = FixtureProvider()
        val session = NativeTagSession(provider, 0) { true }

        val (firstCaps, firstPage) = session.catalogWithCapabilities(request, null)
        assertSame(provider.lastCapabilities, firstCaps)
        assertEquals(1, provider.capabilityCalls)
        assertEquals("next", firstPage?.nextCursor)

        val (secondCaps, secondPage) = session.catalogWithCapabilities(request, "next")
        assertSame(provider.lastCapabilities, secondCaps)
        assertEquals(2, provider.capabilityCalls)
        assertEquals(2, provider.pageCalls)
        assertNull(secondPage?.nextCursor)
        assertThrows(IllegalStateException::class.java) {
            session.catalogWithCapabilities(request, "next")
        }
        assertEquals(2, provider.pageCalls)
    }

    @Test
    fun unsupportedCatalogDoesNotFetchAProviderPage() {
        val provider = FixtureProvider(false)
        val session = NativeTagSession(provider, 0) { true }

        val (capabilities, page) = session.catalogWithCapabilities(request, null)
        assertSame(provider.lastCapabilities, capabilities)
        assertNull(page)
        assertEquals(1, provider.capabilityCalls)
        assertEquals(0, provider.pageCalls)
    }

    private class FixtureProvider(private val supportsCatalog: Boolean = true) : TagCatalogProvider {
        var capabilityCalls = 0
        var pageCalls = 0
        var lastCapabilities: TagCapabilities? = null

        override fun getTagCapabilities(context: TagQueryContext): TagCapabilities {
            return TagCapabilities(supportsCatalog, false, emptyList(), emptyList(), emptySet(), false, false).also {
                capabilityCalls++
                lastCapabilities = it
            }
        }

        override fun getTags(request: TagBrowseRequest, cursor: String?): TagPage {
            pageCalls++
            return TagPage(listOf(TagCatalogEntry("tag-$pageCalls", "Tag $pageCalls", null)), if (cursor == null) "next" else null)
        }

        override fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage {
            error("Unexpected content request")
        }

        override fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage {
            error("Unexpected options request")
        }
    }
}
