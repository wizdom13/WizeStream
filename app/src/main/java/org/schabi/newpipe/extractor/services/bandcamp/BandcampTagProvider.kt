/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.bandcamp

import java.io.IOException
import java.net.URI
import org.jsoup.Jsoup
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCapabilities
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry
import org.schabi.newpipe.extractor.plugin.TagCatalogLimits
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

/** The provider-published tags page, not a sample of tracks or a keyword-search substitute. */
internal class BandcampTagProvider(
    private val fetch: () -> String = {
        val response = NewPipe.getDownloader().get(CATALOG_URL)
        if (response.responseCode() !in 200..299 || !isCatalogUrl(response.latestUrl())) {
            throw IOException("Bandcamp tag catalog unavailable")
        }
        response.responseBody()
    }
) : TagCatalogProvider {
    private data class Snapshot(
        val request: TagBrowseRequest,
        val generation: Long,
        val tags: List<TagCatalogEntry>,
        var next: String? = null
    )

    private var snapshot: Snapshot? = null
    private var generation = 0L

    override fun getTagCapabilities(context: TagQueryContext): TagCapabilities = TagCapabilities(
        true,
        false,
        listOf(
            TagFilterGroup(
                KIND,
                "Tag type",
                TagFilterKind.OTHER,
                1,
                false,
                listOf(TagFilterOption(MUSIC, "Music tags"), TagFilterOption(LOCATION, "Location tags"))
            )
        ),
        emptyList(),
        emptySet(),
        false,
        false
    )

    @Synchronized
    override fun getTags(request: TagBrowseRequest, cursor: String?): TagPage {
        require(request.selections.keys.all { it == KIND })
        val kinds = request.selections[KIND].orEmpty()
        require(kinds.size <= 1 && kinds.all { it == MUSIC || it == LOCATION })
        val current: Snapshot
        val offset: Int
        if (cursor == null) {
            snapshot = null
            val labels = parse(fetch()).filter { (kind, tag) ->
                (kinds.isEmpty() || kind in kinds) && tag.label.contains(request.query.trim(), ignoreCase = true)
            }.map { it.second }.distinctBy { it.id }
            current = Snapshot(request, ++generation, labels)
            snapshot = current
            offset = 0
        } else {
            current = checkNotNull(snapshot) { "Bandcamp tag catalog not loaded" }
            check(current.request === request && current.next == cursor) { "Stale Bandcamp tag cursor" }
            offset = cursor.substringAfter(':').toIntOrNull() ?: throw ParsingException("Invalid Bandcamp tag cursor")
            check(offset in 1 until current.tags.size)
        }
        val end = minOf(offset + request.pageSize, current.tags.size)
        current.next = if (end < current.tags.size) "${current.generation}:$end" else null
        return TagPage(current.tags.subList(offset, end), current.next)
    }

    override fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage = throw UnsupportedOperationException("Bandcamp native tag content is not qualified")

    override fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage = throw UnsupportedOperationException("Bandcamp has no dynamic catalog facets")

    companion object {
        private const val CATALOG_URL = "https://bandcamp.com/tags"
        private const val KIND = "tag-kind"
        private const val MUSIC = "music"
        private const val LOCATION = "location"
        private const val MAX_DOCUMENT_CHARS = 2_000_000
        private const val MAX_TAGS = 2_000
        private const val DISCOVER_PREFIX = "/discover/"

        private fun safeOrigin(uri: URI): Boolean = uri.scheme == "https" &&
            uri.host in listOf("bandcamp.com", "www.bandcamp.com") &&
            uri.port in listOf(-1, 443) && uri.rawUserInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null

        private fun isCatalogUrl(value: String): Boolean = runCatching {
            val uri = URI(value)
            safeOrigin(uri) && uri.path.trimEnd('/') == "/tags"
        }.getOrDefault(false)

        internal fun parse(html: String): List<Pair<String, TagCatalogEntry>> {
            if (html.length > MAX_DOCUMENT_CHARS) throw ParsingException("Bandcamp tag catalog exceeds the size limit")
            val doc = Jsoup.parse(html, CATALOG_URL)
            val result = LinkedHashMap<Pair<String, String>, TagCatalogEntry>()
            var section: String? = null
            for (element in doc.select("h1,h2,h3,h4,h5,h6,a[href]")) {
                if (element.tagName() != "a") {
                    section = when {
                        element.text().equals("tags", ignoreCase = true) -> MUSIC
                        element.text().equals("locations", ignoreCase = true) -> LOCATION
                        else -> null
                    }
                    continue
                }
                val kind = section ?: continue
                // Resolve against the fixed provider page, not an HTML-supplied base URL.
                val uri = runCatching { URI(CATALOG_URL).resolve(element.attr("href")) }.getOrNull() ?: continue
                if (!safeOrigin(uri) || !uri.rawPath.startsWith(DISCOVER_PREFIX)) continue
                val id = uri.rawPath.removePrefix(DISCOVER_PREFIX)
                val decoded = uri.path.removePrefix(DISCOVER_PREFIX)
                if (decoded.isBlank() || decoded in listOf(".", "..") || '/' in decoded || '\\' in decoded ||
                    decoded.any(Char::isISOControl)
                ) {
                    continue
                }
                val label = element.text().trim()
                if (id.length > TagCatalogLimits.MAX_ID_LENGTH || label.length > TagCatalogLimits.MAX_LABEL_LENGTH) continue
                val tag = runCatching { TagCatalogEntry(id, label, null) }.getOrNull() ?: continue
                result.putIfAbsent(kind to id, tag)
                if (result.size >= MAX_TAGS) break
            }
            if (result.isEmpty()) throw ParsingException("Bandcamp did not return the published tag catalog")
            return result.map { (key, tag) -> key.first to tag }
        }
    }
}
