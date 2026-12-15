/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCapabilities
import org.schabi.newpipe.extractor.plugin.TagCatalogProvider
import org.schabi.newpipe.extractor.plugin.TagContentPage
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagFilterGroup
import org.schabi.newpipe.extractor.plugin.TagOptionsPage
import org.schabi.newpipe.extractor.plugin.TagOptionsRequest
import org.schabi.newpipe.extractor.plugin.TagPage
import org.schabi.newpipe.extractor.plugin.TagQueryContext

/** Worker-owned candidate session; only qualified host transports may construct it. */
internal class NativeTagSession(
    private val provider: TagCatalogProvider,
    private val serviceId: Int,
    private val currentOwner: () -> Boolean
) {
    @Volatile private var retired = false
    private var catalogRequest: TagBrowseRequest? = null
    private var contentRequest: TagContentRequest? = null
    private var optionsRequest: TagOptionsRequest? = null
    private val catalogCursors = CursorChain()
    private val contentCursors = CursorChain()
    private val optionsCursors = CursorChain()

    fun retire() {
        retired = true
    }

    private fun requireCurrent() {
        check(!retired && !Thread.currentThread().isInterrupted && currentOwner()) { "Tag session retired" }
    }

    fun capabilities(context: TagQueryContext): TagCapabilities {
        requireCurrent()
        val result = provider.getTagCapabilities(context)
        requireCurrent()
        return result
    }

    fun catalog(request: TagBrowseRequest, cursor: String?): TagPage {
        return requireNotNull(catalogWithCapabilities(request, cursor).second)
    }

    /** Return the same capability snapshot used to validate and fetch this page. */
    @Synchronized
    fun catalogWithCapabilities(request: TagBrowseRequest, cursor: String?): Pair<TagCapabilities, TagPage?> {
        requireCurrent()
        val capabilities = capabilities(request.context)
        if (!capabilities.supportsCatalog) return capabilities to null
        if (cursor == null) catalogRequest = request
        check(catalogRequest === request) { "Catalog continuation request changed" }
        catalogCursors.begin(cursor)
        validate(request.selections, capabilities.catalogFilters)
        val page = provider.getTags(request, cursor)
        requireCurrent()
        check(page.entries.size <= request.pageSize)
        catalogCursors.finish(page.nextCursor)
        return capabilities to page
    }

    @Synchronized
    fun content(request: TagContentRequest, cursor: String?): TagContentPage {
        requireCurrent()
        if (cursor == null) contentRequest = request
        check(contentRequest === request) { "Content continuation request changed" }
        contentCursors.begin(cursor)
        val capabilities = capabilities(request.context)
        validateContent(request, capabilities)
        val page = provider.getTagContent(request, cursor)
        requireCurrent()
        check(page.items.size <= request.pageSize && page.items.all { it.serviceId == serviceId })
        check(capabilities.supportsRelatedTags || page.relatedTags.isEmpty())
        contentCursors.finish(page.nextCursor)
        return page
    }

    /** Search only a declared, searchable facet; its cursor never belongs to a result page. */
    @Synchronized
    fun options(request: TagOptionsRequest, cursor: String?): TagOptionsPage {
        requireCurrent()
        if (cursor == null) optionsRequest = request
        check(optionsRequest === request) { "Tag option continuation request changed" }
        optionsCursors.begin(cursor)

        val browse = request.browseRequest
        val groups = if (browse != null) {
            val capabilities = capabilities(browse.context)
            require(capabilities.supportsCatalog)
            validate(browse.selections, capabilities.catalogFilters)
            capabilities.catalogFilters
        } else {
            val content = requireNotNull(request.contentRequest)
            val capabilities = capabilities(content.context)
            validateContent(content, capabilities)
            capabilities.contentFilters
        }
        require(groups.any { it.id == request.groupId && it.searchable })
        requireCurrent()
        val page = provider.searchTagOptions(request, cursor)
        requireCurrent()
        check(page.options.size <= request.pageSize)
        optionsCursors.finish(page.nextCursor)
        return page
    }

    private fun validateContent(request: TagContentRequest, capabilities: TagCapabilities) {
        require(capabilities.supportsTagContent && request.combination in capabilities.combinations)
        require(request.excludedTagIds.isEmpty() || capabilities.supportsExclusions)
        validate(request.selections, capabilities.contentFilters)
    }

    internal class CursorChain {
        private val seen = HashSet<String>()
        private var next: String? = null

        fun begin(cursor: String?) {
            if (cursor == null) {
                seen.clear()
                next = null
            } else {
                check(cursor == next && cursor in seen) { "Stale tag continuation" }
            }
        }

        fun finish(cursor: String?) {
            if (cursor != null) {
                check(seen.size < 500 && seen.add(cursor)) { "Cyclic or oversized tag continuation" }
            }
            next = cursor
        }
    }

    private fun validate(selections: Map<String, List<String>>, groups: List<TagFilterGroup>) {
        for ((id, values) in selections) {
            val group = requireNotNull(groups.firstOrNull { it.id == id })
            require(values.size <= group.maxSelections)
            require(group.searchable || values.all { value -> group.options.any { it.id == value } })
        }
    }
}
