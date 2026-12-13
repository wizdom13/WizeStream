/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCapabilities
import org.schabi.newpipe.extractor.plugin.TagCatalogProvider
import org.schabi.newpipe.extractor.plugin.TagCombination
import org.schabi.newpipe.extractor.plugin.TagContentPage
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagFilterGroup
import org.schabi.newpipe.extractor.plugin.TagFilterKind
import org.schabi.newpipe.extractor.plugin.TagFilterOption
import org.schabi.newpipe.extractor.plugin.TagOptionsPage
import org.schabi.newpipe.extractor.plugin.TagOptionsRequest
import org.schabi.newpipe.extractor.plugin.TagPage
import org.schabi.newpipe.extractor.plugin.TagQueryContext

class NativeTagOptionsTest {
    private val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)
    private val browse = TagBrowseRequest(context, "", emptyMap())
    private val provider = Provider()
    private var current = true
    private val session = NativeTagSession(provider, 0) { current }

    @Test
    fun optionCursorIsBoundToTheExactSearchAndDoesNotReplaceCatalogCursor() {
        val request = TagOptionsRequest(browse, null, "language", "en")
        assertEquals("catalog-next", session.catalog(browse, null).nextCursor)
        assertEquals("option-next", session.options(request, null).nextCursor)
        assertNull(session.catalog(browse, "catalog-next").nextCursor)

        expectInvalid<IllegalStateException> {
            session.options(TagOptionsRequest(browse, null, "language", "fr"), "option-next")
        }
        assertEquals(listOf(null), provider.calls)
        val page = session.options(request, "option-next")
        assertEquals("English", page.options.single().label)
        assertNull(page.nextCursor)
        assertEquals(listOf(null, "option-next"), provider.calls)
    }

    @Test
    fun rejectsStaticUnknownAndUnsupportedContentFiltersBeforeOptionLookup() {
        expectInvalid<IllegalArgumentException> {
            session.options(TagOptionsRequest(browse, null, "category", ""), null)
        }
        expectInvalid<IllegalArgumentException> {
            session.options(TagOptionsRequest(browse, null, "unknown", ""), null)
        }
        val unsupported = TagContentRequest(context, listOf("topic"), TagCombination.ANY, emptyList(), emptyMap())
        expectInvalid<IllegalArgumentException> {
            session.options(TagOptionsRequest(null, unsupported, "language", ""), null)
        }
        assertEquals(0, provider.calls.size)

        val supported = TagContentRequest(context, listOf("topic"), TagCombination.ALL, emptyList(), emptyMap())
        session.options(TagOptionsRequest(null, supported, "language", ""), null)
        assertEquals(1, provider.calls.size)
    }

    @Test
    fun oversizedResultDoesNotAdmitItsContinuation() {
        val request = TagOptionsRequest(browse, null, "language", "", pageSize = 1)
        provider.answer = { TagOptionsPage(listOf(english, french), "invalid-next") }
        expectInvalid<IllegalStateException> { session.options(request, null) }
        expectInvalid<IllegalStateException> { session.options(request, "invalid-next") }
        assertEquals(1, provider.calls.size)
    }

    @Test
    fun retiredOwnerRejectsLateResultAndFurtherOptionRequests() {
        val request = TagOptionsRequest(browse, null, "language", "")
        provider.answer = {
            current = false
            TagOptionsPage(listOf(english), "option-next")
        }
        expectInvalid<IllegalStateException> { session.options(request, null) }
        expectInvalid<IllegalStateException> { session.options(request, null) }
        assertEquals(1, provider.calls.size)
    }

    @Test
    fun repeatedOptionCursorIsRejected() {
        val request = TagOptionsRequest(browse, null, "language", "")
        provider.answer = { TagOptionsPage(listOf(english), "same") }
        session.options(request, null)
        expectInvalid<IllegalStateException> { session.options(request, "same") }
    }

    private inline fun <reified T : Exception> expectInvalid(block: () -> Unit) {
        try {
            block()
            fail("Expected " + T::class.java.simpleName)
        } catch (error: Exception) {
            if (error !is T) throw error
        }
    }

    private class Provider : TagCatalogProvider {
        val calls = mutableListOf<String?>()
        var answer: (String?) -> TagOptionsPage = { cursor ->
            TagOptionsPage(listOf(english), if (cursor == null) "option-next" else null)
        }

        override fun getTagCapabilities(context: TagQueryContext): TagCapabilities {
            val language = TagFilterGroup("language", "Language", TagFilterKind.CONTENT_LANGUAGE, 2, true, emptyList())
            val category = TagFilterGroup(
                "category",
                "Category",
                TagFilterKind.CATEGORY,
                1,
                false,
                listOf(TagFilterOption("science", "Science"))
            )
            return TagCapabilities(true, true, listOf(language, category), listOf(language), setOf(TagCombination.ALL), false, false)
        }

        override fun getTags(request: TagBrowseRequest, cursor: String?): TagPage = TagPage(emptyList(), if (cursor == null) "catalog-next" else null)

        override fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage = TagContentPage(emptyList(), emptyList(), null)

        override fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage {
            calls.add(cursor)
            return answer(cursor)
        }
    }

    private companion object {
        val english = TagFilterOption("en", "English")
        val french = TagFilterOption("fr", "French")
    }
}
