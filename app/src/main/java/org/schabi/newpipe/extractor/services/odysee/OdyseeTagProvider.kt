/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.odysee

import com.grack.nanojson.JsonObject
import java.math.BigDecimal
import java.util.Locale
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCapabilities
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry
import org.schabi.newpipe.extractor.plugin.TagCatalogProvider
import org.schabi.newpipe.extractor.plugin.TagCombination
import org.schabi.newpipe.extractor.plugin.TagContentPage
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagOptionsPage
import org.schabi.newpipe.extractor.plugin.TagOptionsRequest
import org.schabi.newpipe.extractor.plugin.TagPage
import org.schabi.newpipe.extractor.plugin.TagQueryContext
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/** Published provider vocabulary and native exact tag search, independent of user follows. */
internal class OdyseeTagProvider(
    private val serviceId: Int,
    private val rpc: (String, JsonObject) -> JsonObject = OdyseeApi::rpc
) : TagCatalogProvider {
    private class CursorOwner<T>(val request: T, val generation: Long, var next: String? = null)

    private var catalog: CursorOwner<TagBrowseRequest>? = null
    private var content: CursorOwner<TagContentRequest>? = null
    private var generation = 0L

    override fun getTagCapabilities(context: TagQueryContext): TagCapabilities = TagCapabilities(
        true,
        true,
        emptyList(),
        emptyList(),
        setOf(TagCombination.ANY),
        false,
        false
    )

    @Synchronized
    override fun getTags(request: TagBrowseRequest, cursor: String?): TagPage {
        require(request.selections.isEmpty())
        val owner = if (cursor == null) {
            CursorOwner(request, ++generation).also { catalog = it }
        } else {
            requireOwner(catalog, request, cursor)
        }
        val query = request.query.trim().lowercase(Locale.ROOT)
        val tags = OdyseePublishedTags.known.filter { it.contains(query) }
        val start = if (cursor == null) 0 else position(cursor)
        check(start in 0..tags.size)
        val end = minOf(start + request.pageSize, tags.size)
        owner.next = if (end < tags.size) owner.generation.toString() + ":" + end else null
        return TagPage(tags.subList(start, end).map { TagCatalogEntry(it, it, null) }, owner.next)
    }

    @Synchronized
    override fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage {
        require(request.combination == TagCombination.ANY && request.excludedTagIds.isEmpty() && request.selections.isEmpty())
        require(request.tagIds.all { it in OdyseePublishedTags.known })
        val owner = if (cursor == null) {
            CursorOwner(request, ++generation).also { content = it }
        } else {
            requireOwner(content, request, cursor)
        }
        val page = if (cursor == null) 1 else position(cursor)
        check(page in 1..MAX_PAGES)
        val params = JsonObject().apply {
            put("claim_type", listOf("stream"))
            put("stream_types", listOf("video"))
            put("has_source", true)
            put("fee_amount", "<=0")
            put("any_tags", request.tagIds)
            put("not_tags", OdyseePublishedTags.excluded.toList() + RESTRICTED_TAGS)
            put("order_by", listOf("release_time"))
            put("page", page)
            put("page_size", request.pageSize)
            put("no_totals", true)
        }
        val result = rpc("claim_search", params)["result"] as? JsonObject
            ?: throw ParsingException("Invalid Odysee tag search result")
        val rows = result["items"] as? List<*>
            ?: throw ParsingException("Missing Odysee tag search items")
        if (rows.size > request.pageSize) throw ParsingException("Oversized Odysee tag page")
        val requested = request.tagIds.toSet()
        val items = rows.mapNotNull { row ->
            (row as? JsonObject)?.let { item(it, requested) }
        }.distinctBy { it.url }
        owner.next = if (rows.size == request.pageSize && page < MAX_PAGES) owner.generation.toString() + ":" + (page + 1) else null
        return TagContentPage(items, emptyList(), owner.next)
    }

    private fun item(claim: JsonObject, requested: Set<String>): StreamInfoItem? {
        val value = claim["value"] as? JsonObject ?: return null
        if (claim.getString("value_type") != "stream" || value["source"] !is JsonObject) return null
        if (value.getString("stream_type") != "video" && value["video"] !is JsonObject) return null
        val tags = (value["tags"] as? List<*>)?.filterIsInstance<String>()?.map { it.lowercase(Locale.ROOT) } ?: return null
        if (tags.none { it in requested } || tags.any(::restricted)) return null
        if (value.has("fee")) {
            val fee = value["fee"] as? JsonObject ?: return null
            val amount = fee["amount"]?.toString()?.toBigDecimalOrNull() ?: return null
            if (amount.compareTo(BigDecimal.ZERO) != 0) return null
        }
        val id = claim.getString("claim_id", "")
        if (!id.matches(CLAIM_ID)) return null
        val uri = claim.getString("permanent_url", "")
        if (!uri.startsWith("lbry://") || !uri.endsWith("#" + id, ignoreCase = true)) return null
        val url = OdyseeApi.webUrl(uri)
        if (!OdyseeStreamLinkHandlerFactory.INSTANCE.acceptUrl(url)) return null
        val title = value.getString("title", "").ifBlank { claim.getString("name", "") }
        if (title.isBlank() || title.length > 512 || title.any(Char::isISOControl)) return null
        return StreamInfoItem(serviceId, url, title, StreamType.VIDEO_STREAM)
    }

    override fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage = throw UnsupportedOperationException("Odysee tag facets are not qualified")

    private fun <T> requireOwner(owner: CursorOwner<T>?, request: T, cursor: String): CursorOwner<T> {
        check(owner != null && owner.request === request && owner.next == cursor) { "Stale Odysee tag cursor" }
        return owner
    }

    private fun position(cursor: String): Int = cursor.substringAfter(':').toIntOrNull() ?: throw ParsingException("Invalid Odysee tag cursor")

    companion object {
        private const val MAX_PAGES = 500
        private val CLAIM_ID = Regex("[0-9a-fA-F]{40}")
        private val RESTRICTED_TAGS = setOf("c:unlisted", "c:private", "c:members-only", "c:purchase", "c:rental", "c:scheduled:hide")

        private fun restricted(tag: String): Boolean = tag in OdyseePublishedTags.excluded || tag in RESTRICTED_TAGS ||
            tag.startsWith("purchase:") || tag.startsWith("rental:")
    }
}
