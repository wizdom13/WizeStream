/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.niconico

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import java.io.IOException
import java.net.URI
import org.jsoup.Jsoup
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCapabilities
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry
import org.schabi.newpipe.extractor.plugin.TagCatalogProvider
import org.schabi.newpipe.extractor.plugin.TagContentPage
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagFilterGroup
import org.schabi.newpipe.extractor.plugin.TagFilterKind
import org.schabi.newpipe.extractor.plugin.TagFilterOption
import org.schabi.newpipe.extractor.plugin.TagOptionsPage
import org.schabi.newpipe.extractor.plugin.TagOptionsRequest
import org.schabi.newpipe.extractor.plugin.TagPage
import org.schabi.newpipe.extractor.plugin.TagQueryContext

/** Only the provider's published ranking trend tags, never tags sampled from ranked videos. */
internal class NiconicoTagProvider(
    private val fetch: (String) -> String = { group ->
        val response = NewPipe.getDownloader().get(rankingUrl(group), NiconicoService.LOCALE)
        if (response.responseCode() !in 200..299 || !isRankingUrl(response.latestUrl(), group)) {
            throw IOException("NicoNico ranking tags unavailable")
        }
        response.responseBody()
    }
) : TagCatalogProvider {
    private data class Catalog(
        val request: TagBrowseRequest,
        val generation: Long,
        val groups: List<TagFilterOption>,
        val position: Int = 0,
        val pending: List<TagCatalogEntry> = emptyList(),
        val seen: Set<String> = emptySet(),
        val page: Int = 0,
        val next: String? = null
    )

    private data class Options(
        val request: TagOptionsRequest,
        val generation: Long,
        val values: List<TagFilterOption>,
        val next: String? = null
    )

    private var catalog: Catalog? = null
    private var options: Options? = null
    private var generation = 0L

    override fun getTagCapabilities(context: TagQueryContext): TagCapabilities = TagCapabilities(
        true,
        false,
        listOf(TagFilterGroup(GROUP, "Ranking group", TagFilterKind.CATEGORY, 1, true, emptyList())),
        emptyList(),
        emptySet(),
        false,
        false
    )

    @Synchronized
    override fun getTags(request: TagBrowseRequest, cursor: String?): TagPage {
        require(request.selections.keys.all { it == GROUP })
        val selected = request.selections[GROUP].orEmpty()
        require(selected.size <= 1)

        val current = if (cursor == null) {
            catalog = null
            val groups = parseGroups(fetchPage(ALL))
            require(selected.all { id -> groups.any { it.id == id } })
            Catalog(request, ++generation, groups.filter { selected.isEmpty() || it.id in selected })
        } else {
            checkNotNull(catalog).also {
                check(it.request === request && it.next == cursor) { "Stale NicoNico tag cursor" }
            }
        }

        // A short or empty page can have a continuation. Bound each page's network work,
        // and commit the cursor only after all of its responses have been accepted.
        var position = current.position
        val pending = ArrayDeque(current.pending)
        val seen = current.seen.toMutableSet()
        val entries = ArrayList<TagCatalogEntry>()
        var requests = 0
        while (entries.size < request.pageSize) {
            if (pending.isNotEmpty()) {
                entries.add(pending.removeFirst())
                continue
            }
            if (position >= current.groups.size || requests >= MAX_GROUP_REQUESTS_PER_PAGE) break
            val group = current.groups[position++].id
            requests++
            parseTags(fetchPage(group), group).forEach { tag ->
                if (tag.label.contains(request.query.trim(), ignoreCase = true) && seen.add(tag.id)) {
                    pending.addLast(tag)
                }
            }
        }
        val page = current.page + 1
        val next = if (pending.isNotEmpty() || position < current.groups.size) {
            current.generation.toString() + ":" + page
        } else {
            null
        }
        catalog = current.copy(position = position, pending = pending.toList(), seen = seen, page = page, next = next)
        return TagPage(entries, next)
    }

    @Synchronized
    override fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage {
        require(request.browseRequest != null && request.groupId == GROUP)
        val current = if (cursor == null) {
            options = null
            val groups = parseGroups(fetchPage(ALL)).filter {
                it.label.contains(request.query.trim(), ignoreCase = true)
            }
            Options(request, ++generation, groups)
        } else {
            checkNotNull(options).also {
                check(it.request === request && it.next == cursor) { "Stale NicoNico group cursor" }
            }
        }
        val start = if (cursor == null) 0 else cursor.substringAfter(':').toInt()
        check(start in 0..current.values.size)
        val end = minOf(start + request.pageSize, current.values.size)
        val next = if (end < current.values.size) current.generation.toString() + ":" + end else null
        options = current.copy(next = next)
        return TagOptionsPage(current.values.subList(start, end), next)
    }

    private fun fetchPage(group: String): String {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("NicoNico tag session retired")
        val html = fetch(group)
        if (Thread.currentThread().isInterrupted) throw InterruptedException("NicoNico tag session retired")
        return html
    }

    override fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage {
        throw UnsupportedOperationException("NicoNico exact tag content is not qualified")
    }

    companion object {
        private const val GROUP = "ranking-group"
        private const val ALL = "all"
        private const val BASE_PATH = "/ranking/genre/"
        private const val MAX_GROUPS = 32
        private const val MAX_GROUP_REQUESTS_PER_PAGE = 4
        private const val MAX_TAGS_PER_GROUP = 256
        private const val MAX_DOCUMENT_CHARS = 4_000_000
        private val KEY = Regex("[A-Za-z0-9_-]{1,64}")

        private fun rankingUrl(group: String): String {
            require(group.matches(KEY))
            return "https://www.nicovideo.jp" + BASE_PATH + group + "?term=24h"
        }

        internal fun isRankingUrl(value: String, group: String): Boolean = runCatching {
            val uri = URI(value)
            val path = uri.rawPath.orEmpty()
            val key = path.removePrefix(BASE_PATH)
            uri.scheme == "https" && uri.host == "www.nicovideo.jp" &&
                uri.port in listOf(-1, 443) && uri.rawUserInfo == null && uri.rawFragment == null &&
                (uri.rawQuery == null || uri.rawQuery == "term=24h") &&
                path.startsWith(BASE_PATH) && key.matches(KEY) && (group == ALL || key == group)
        }.getOrDefault(false)

        private fun response(html: String): JsonObject {
            if (html.length > MAX_DOCUMENT_CHARS) throw ParsingException("Oversized NicoNico ranking response")
            val metadata = Jsoup.parse(html).selectFirst("meta[name=server-response]")
                ?: throw ParsingException("Missing NicoNico ranking response")
            val payload = try {
                JsonParser.`object`().from(metadata.attr("content"))
            } catch (error: Exception) {
                throw ParsingException("Invalid NicoNico ranking response", error)
            }
            return (payload["data"] as? JsonObject)?.get("response") as? JsonObject
                ?: throw ParsingException("Missing NicoNico ranking data")
        }

        private fun data(response: JsonObject, operation: String): JsonObject {
            return (response[operation] as? JsonObject)?.get("data") as? JsonObject
                ?: throw ParsingException("Missing NicoNico ranking operation")
        }

        internal fun parseGroups(html: String): List<TagFilterOption> {
            val rows = data(response(html), "\$getTeibanRankingFeaturedKeys")["items"] as? List<*>
                ?: throw ParsingException("Missing NicoNico ranking groups")
            if (rows.size > MAX_GROUPS) throw ParsingException("Oversized NicoNico ranking groups")
            return rows.mapNotNull { value ->
                val group = value as? JsonObject ?: return@mapNotNull null
                // Unknown visibility is not permission to query a group.
                if (group["isEnabled"] != true || group["isImmoral"] != false ||
                    group["isEnabledTrendTag"] != true
                ) {
                    return@mapNotNull null
                }
                val key = group.getString("featuredKey", "")
                if (!key.matches(KEY) || key == ALL) return@mapNotNull null
                runCatching { TagFilterOption(key, group.getString("label", "")) }.getOrNull()
            }.distinctBy { it.id }.also {
                if (it.isEmpty()) throw ParsingException("No eligible NicoNico trend-tag groups")
            }
        }

        internal fun parseTags(html: String, group: String): List<TagCatalogEntry> {
            val response = response(html)
            val ranking = data(response, "\$getTeibanRanking")
            if (ranking.getString("featuredKey", "") != group) {
                throw ParsingException("NicoNico ranking group changed")
            }
            val tags = data(response, "\$getTeibanRankingFeaturedKeyAndTrendTags")["trendTags"] as? List<*>
                ?: throw ParsingException("Missing published NicoNico trend tags")
            if (tags.size > MAX_TAGS_PER_GROUP || tags.any { it !is String }) {
                throw ParsingException("Invalid NicoNico trend tags")
            }
            return tags.filterIsInstance<String>().mapNotNull {
                runCatching { TagCatalogEntry(it, it, null) }.getOrNull()
            }.distinctBy { it.id }
        }
    }
}
