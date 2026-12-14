/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.vimeo

import com.grack.nanojson.JsonObject
import java.net.URI
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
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

/** Conservative initial path vocabulary; no encoded delimiters or arbitrary API endpoints. */
internal object VimeoTagPath {
    private val WORD = Regex("[A-Za-z0-9_-]{1,128}")
    private val PATH = Regex("/tags/([A-Za-z0-9_-]{1,128})(/videos)?")

    fun word(value: String): String = value.trim().also {
        require(WORD.matches(it)) { "Enter a single Vimeo tag using letters, digits, hyphens or underscores" }
    }

    fun matches(path: String): Boolean = PATH.matches(path)

    fun identity(path: String): String? = PATH.matchEntire(path)?.takeIf { it.groupValues[2].isEmpty() }?.groupValues?.get(1)
}

/** Official, user-configured public-only API. Exact lookup, not an enumerated global catalog. */
internal class VimeoTagProvider(
    private val serviceId: Int,
    private val configured: () -> Boolean = VimeoPublicApi::isConfigured,
    private val get: (String) -> JsonObject = { VimeoPublicApi.getJson(it) }
) : TagCatalogProvider {
    private data class CursorOwner(
        val request: TagContentRequest,
        val generation: Long,
        val page: Int = 1,
        val next: String? = null,
        val seen: Set<String> = emptySet()
    )

    private var owner: CursorOwner? = null
    private var generation = 0L

    override fun getTagCapabilities(context: TagQueryContext): TagCapabilities {
        val available = configured()
        return TagCapabilities(
            available,
            available,
            emptyList(),
            emptyList(),
            if (available) setOf(TagCombination.ANY) else emptySet(),
            false,
            false
        )
    }

    @Synchronized
    override fun getTags(request: TagBrowseRequest, cursor: String?): TagPage {
        require(cursor == null && request.selections.isEmpty())
        requireCurrent()
        if (request.query.isBlank()) return TagPage(emptyList(), null)
        val tag = VimeoTagPath.word(request.query)
        val response = try {
            load("/tags/" + tag)
        } catch (_: ContentNotAvailableException) {
            requireCurrent()
            return TagPage(emptyList(), null)
        }
        val entry = parseTag(response, tag)
        return TagPage(listOf(entry), null)
    }

    @Synchronized
    override fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage {
        require(request.tagIds.size == 1 && request.combination == TagCombination.ANY)
        require(request.excludedTagIds.isEmpty() && request.selections.isEmpty())
        requireCurrent()
        val tag = VimeoTagPath.word(request.tagIds.single())
        val current = if (cursor == null) {
            owner = null
            CursorOwner(request, ++generation)
        } else {
            checkNotNull(owner).also {
                check(it.request === request && it.next == cursor) { "Stale Vimeo tag cursor" }
            }
        }
        val path = "/tags/" + tag + "/videos"
        val url = path + "?page=" + current.page + "&per_page=" + request.pageSize
        val response = load(url)
        val rows = VimeoApiCollection.items(response)
        if (rows.size > request.pageSize) throw ParsingException("Oversized Vimeo tag video page")
        val nextPage = VimeoApiCollection.next(response, path, url)
        if (nextPage != null) {
            val query = URI(nextPage.url).rawQuery.orEmpty().split('&').toSet()
            val expected = setOf("page=" + (current.page + 1), "per_page=" + request.pageSize)
            if (query != expected) throw ParsingException("Vimeo tag continuation changed the request")
        }
        val seen = current.seen.toMutableSet()
        val items = rows.mapNotNull { publicItem(it, serviceId) }.filter { seen.add(it.url) }
        val next = if (nextPage != null && current.page < MAX_PAGES) {
            current.generation.toString() + ":" + (current.page + 1)
        } else {
            null
        }
        requireCurrent()
        owner = current.copy(page = current.page + 1, next = next, seen = seen)
        return TagContentPage(items, emptyList(), next)
    }

    private fun requireCurrent() {
        check(configured()) { "Configure the public Vimeo API token in Settings > Content > Vimeo" }
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Vimeo tag session retired")
    }

    private fun load(path: String): JsonObject {
        requireCurrent()
        val result = get(path)
        requireCurrent()
        return result
    }

    override fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage {
        throw UnsupportedOperationException("Vimeo tag facets are not qualified")
    }

    companion object {
        private const val MAX_PAGES = 100

        internal fun parseTag(response: JsonObject, expected: String): TagCatalogEntry {
            val id = VimeoTagPath.identity(response.getString("uri", ""))
                ?: throw ParsingException("Missing Vimeo tag identity")
            if (!id.equals(expected, ignoreCase = true)) throw ParsingException("Vimeo returned another tag")
            val label = response.getString("name", "").ifBlank { response.getString("tag", "") }
            return try {
                TagCatalogEntry(id, label, null)
            } catch (error: IllegalArgumentException) {
                throw ParsingException("Invalid Vimeo tag metadata", error)
            }
        }

        private fun publicItem(video: JsonObject, serviceId: Int): StreamInfoItem? {
            val privacy = video["privacy"] as? JsonObject ?: return null
            if (privacy.getString("view", "") != "anybody") return null
            val target = VimeoVideoTarget.fromUrl(video["link"] as? String) ?: return null
            if (target.unlistedHash != null || video["uri"] != "/videos/" + target.videoId) return null
            if (video["status"] != null && video["status"] != "available") return null
            return runCatching {
                val extractor = VimeoApiStreamInfoItemExtractor(video)
                val title = extractor.name
                if (title.length > 512 || title.any(Char::isISOControl)) return null
                StreamInfoItem(serviceId, extractor.url, title, extractor.streamType)
            }.getOrNull()
        }
    }
}
