/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.plugin

import java.io.IOException
import java.util.Collections
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

/**
 * Optional, additive native discovery contract implemented on StreamingService.
 * Calls belong on extraction workers. The host owns the service/instance, authorization,
 * profile, request generation and cancellation; cursors are opaque and request-scoped.
 * A provider must reject unsupported combinations, never silently substitute a keyword search.
 */
interface TagCatalogProvider {
    @Throws(IOException::class, ExtractionException::class)
    fun getTagCapabilities(context: TagQueryContext): TagCapabilities

    @Throws(IOException::class, ExtractionException::class)
    fun getTags(request: TagBrowseRequest, cursor: String?): TagPage

    @Throws(IOException::class, ExtractionException::class)
    fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage

    @Throws(IOException::class, ExtractionException::class)
    fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage
}

/** Catalog localization is not evidence of a tag's language or a video's country of origin. */
data class TagQueryContext(val localization: Localization, val contentCountry: ContentCountry)

enum class TagFilterKind {
    TAG_LANGUAGE,
    CONTENT_LANGUAGE,
    CATALOG_COUNTRY,
    CONTENT_COUNTRY,
    CATEGORY,
    PUBLICATION_PERIOD,
    CONTENT_TYPE,
    DURATION,
    SORT,
    OTHER
}

enum class TagCombination { ALL, ANY }

data class TagFilterOption(val id: String, val label: String) {
    init {
        require(TagCatalogLimits.validId(id) && TagCatalogLimits.validLabel(label))
    }
}

/** IDs and meanings are provider-defined; unknown metadata must not be fabricated. */
class TagFilterGroup(
    val id: String,
    val label: String,
    val kind: TagFilterKind,
    val maxSelections: Int,
    val searchable: Boolean,
    options: List<TagFilterOption>
) {
    val options: List<TagFilterOption> = TagCatalogLimits.snapshotOptions(options)

    init {
        require(TagCatalogLimits.validId(id) && TagCatalogLimits.validLabel(label))
        require(maxSelections in 1..TagCatalogLimits.MAX_SELECTIONS)
        require(searchable || this.options.isNotEmpty())
    }
}

/** Catalog and tag-content support are independent; filter groups may differ between them. */
class TagCapabilities(
    val supportsCatalog: Boolean,
    val supportsTagContent: Boolean,
    catalogFilters: List<TagFilterGroup>,
    contentFilters: List<TagFilterGroup>,
    combinations: Set<TagCombination>,
    val supportsExclusions: Boolean,
    val supportsRelatedTags: Boolean
) {
    val catalogFilters: List<TagFilterGroup> = TagCatalogLimits.snapshotGroups(catalogFilters)
    val contentFilters: List<TagFilterGroup> = TagCatalogLimits.snapshotGroups(contentFilters)
    val combinations: Set<TagCombination> = Collections.unmodifiableSet(LinkedHashSet(combinations))

    init {
        require(supportsCatalog || this.catalogFilters.isEmpty())
        require(supportsTagContent == this.combinations.isNotEmpty())
        require(supportsTagContent || this.contentFilters.isEmpty() && !supportsExclusions && !supportsRelatedTags)
    }
}

/** Omitted selections mean provider defaults, not invented filters. */
class TagBrowseRequest(
    val context: TagQueryContext,
    val query: String,
    selections: Map<String, List<String>>,
    val pageSize: Int = TagCatalogLimits.MAX_PAGE_SIZE
) {
    val selections: Map<String, List<String>> = TagCatalogLimits.snapshotSelections(selections)

    init {
        require(TagCatalogLimits.validQuery(query))
        require(pageSize in 1..TagCatalogLimits.MAX_PAGE_SIZE)
    }
}

/** Native IDs must come from this provider, not from normalized local tag strings. */
class TagContentRequest(
    val context: TagQueryContext,
    tagIds: List<String>,
    val combination: TagCombination,
    excludedTagIds: List<String>,
    selections: Map<String, List<String>>,
    val pageSize: Int = TagCatalogLimits.MAX_PAGE_SIZE
) {
    val tagIds: List<String> = TagCatalogLimits.snapshotIds(tagIds)
    val excludedTagIds: List<String> = TagCatalogLimits.snapshotIds(excludedTagIds)
    val selections: Map<String, List<String>> = TagCatalogLimits.snapshotSelections(selections)

    init {
        require(this.tagIds.isNotEmpty())
        require(this.tagIds.intersect(this.excludedTagIds.toSet()).isEmpty())
        require(pageSize in 1..TagCatalogLimits.MAX_PAGE_SIZE)
    }
}

/** Search a dynamic filter group within exactly one catalog or content request. */
class TagOptionsRequest(
    val browseRequest: TagBrowseRequest?,
    val contentRequest: TagContentRequest?,
    val groupId: String,
    val query: String,
    val pageSize: Int = TagCatalogLimits.MAX_PAGE_SIZE
) {
    init {
        require((browseRequest != null) != (contentRequest != null))
        require(TagCatalogLimits.validId(groupId) && TagCatalogLimits.validQuery(query))
        require(pageSize in 1..TagCatalogLimits.MAX_PAGE_SIZE)
    }
}

/** Count is the provider's count of associated content in this query scope, or null if unknown. */
data class TagCatalogEntry(val id: String, val label: String, val contentCount: Long?) {
    init {
        require(TagCatalogLimits.validId(id) && TagCatalogLimits.validLabel(label))
        require(contentCount == null || contentCount >= 0)
    }
}

class TagPage(entries: List<TagCatalogEntry>, val nextCursor: String?) {
    val entries: List<TagCatalogEntry> = TagCatalogLimits.snapshotEntries(entries)

    init {
        require(TagCatalogLimits.validCursor(nextCursor))
    }
}

/** Mixed stream/playlist/channel results reuse extractor items. The host must validate and
 * detach mutable item fields at its trust boundary; this page snapshots only list membership.
 */
class TagContentPage(items: List<InfoItem>, relatedTags: List<TagCatalogEntry>, val nextCursor: String?) {
    val items: List<InfoItem> = Collections.unmodifiableList(ArrayList(items))
    val relatedTags: List<TagCatalogEntry> = TagCatalogLimits.snapshotEntries(relatedTags)

    init {
        require(this.items.size <= TagCatalogLimits.MAX_PAGE_SIZE)
        require(TagCatalogLimits.validCursor(nextCursor))
    }
}

class TagOptionsPage(options: List<TagFilterOption>, val nextCursor: String?) {
    val options: List<TagFilterOption> = TagCatalogLimits.snapshotOptions(options)

    init {
        require(TagCatalogLimits.validCursor(nextCursor))
    }
}

object TagCatalogLimits {
    const val MAX_PAGE_SIZE = 100
    const val MAX_GROUPS = 12
    const val MAX_SELECTIONS = 8
    const val MAX_ID_LENGTH = 128
    const val MAX_LABEL_LENGTH = 160
    const val MAX_QUERY_LENGTH = 128
    const val MAX_CURSOR_LENGTH = 2048

    internal fun validId(value: String): Boolean = value.isNotBlank() && value.length <= MAX_ID_LENGTH && value.none(Char::isISOControl)

    internal fun validLabel(value: String): Boolean = value.isNotBlank() && value.length <= MAX_LABEL_LENGTH && value.none(Char::isISOControl)

    internal fun validQuery(value: String): Boolean = value.length <= MAX_QUERY_LENGTH && value.none(Char::isISOControl)

    internal fun validCursor(value: String?): Boolean = value == null || value.isNotBlank() && value.length <= MAX_CURSOR_LENGTH && value.none(Char::isISOControl)

    internal fun snapshotIds(values: List<String>): List<String> {
        require(values.size <= MAX_SELECTIONS)
        require(values.all(::validId) && values.distinct().size == values.size)
        return Collections.unmodifiableList(ArrayList(values))
    }

    internal fun snapshotSelections(values: Map<String, List<String>>): Map<String, List<String>> {
        require(values.size <= MAX_GROUPS)
        val snapshot = LinkedHashMap<String, List<String>>()
        for ((group, ids) in values) {
            require(validId(group))
            val selection = snapshotIds(ids)
            if (selection.isNotEmpty()) snapshot[group] = selection
        }
        return Collections.unmodifiableMap(snapshot)
    }

    internal fun snapshotOptions(values: List<TagFilterOption>): List<TagFilterOption> {
        require(values.size <= MAX_PAGE_SIZE && values.map { it.id }.distinct().size == values.size)
        return Collections.unmodifiableList(ArrayList(values))
    }

    internal fun snapshotEntries(values: List<TagCatalogEntry>): List<TagCatalogEntry> {
        require(values.size <= MAX_PAGE_SIZE && values.map { it.id }.distinct().size == values.size)
        return Collections.unmodifiableList(ArrayList(values))
    }

    internal fun snapshotGroups(values: List<TagFilterGroup>): List<TagFilterGroup> {
        require(values.size <= MAX_GROUPS && values.map { it.id }.distinct().size == values.size)
        return Collections.unmodifiableList(ArrayList(values))
    }
}
