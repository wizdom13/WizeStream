/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCapabilities
import org.schabi.newpipe.extractor.plugin.TagCatalogProvider
import org.schabi.newpipe.extractor.plugin.TagContentPage
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagFilterGroup
import org.schabi.newpipe.extractor.plugin.TagPage

/** Worker-owned candidate session; only qualified host transports may construct it. */
internal class NativeTagSession(
    private val provider: TagCatalogProvider,
    private val serviceId: Int,
    private val currentOwner: () -> Boolean
) {
    @Volatile private var retired = false
    private var catalogRequest: TagBrowseRequest? = null
    private var contentRequest: TagContentRequest? = null
    private val catalogCursors = CursorChain()
    private val contentCursors = CursorChain()

    fun retire() {
        retired = true
    }

    private fun requireCurrent() {
        check(!retired && !Thread.currentThread().isInterrupted && currentOwner()) { "Tag session retired" }
    }

    fun capabilities(context: org.schabi.newpipe.extractor.plugin.TagQueryContext): TagCapabilities {
        requireCurrent()
        val result = provider.getTagCapabilities(context)
        requireCurrent()
        return result
    }

    @Synchronized
    fun catalog(request: TagBrowseRequest, cursor: String?): TagPage {
        if (cursor == null) catalogRequest = request
        check(catalogRequest === request) { "Catalog continuation request changed" }
        catalogCursors.begin(cursor)
        val capabilities = capabilities(request.context)
        require(capabilities.supportsCatalog)
        validate(request.selections, capabilities.catalogFilters)
        val page = provider.getTags(request, cursor)
        requireCurrent()
        check(page.entries.size <= request.pageSize)
        catalogCursors.finish(page.nextCursor)
        return page
    }

    @Synchronized
    fun content(request: TagContentRequest, cursor: String?): TagContentPage {
        if (cursor == null) contentRequest = request
        check(contentRequest === request) { "Content continuation request changed" }
        contentCursors.begin(cursor)
        val capabilities = capabilities(request.context)
        require(capabilities.supportsTagContent && request.combination in capabilities.combinations)
        require(request.excludedTagIds.isEmpty() || capabilities.supportsExclusions)
        validate(request.selections, capabilities.contentFilters)
        val page = provider.getTagContent(request, cursor)
        requireCurrent()
        check(page.items.size <= request.pageSize && page.items.all { it.serviceId == serviceId })
        contentCursors.finish(page.nextCursor)
        check(capabilities.supportsRelatedTags || page.relatedTags.isEmpty())
        return page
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
