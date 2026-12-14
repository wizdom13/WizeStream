/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.soundcloud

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
import org.schabi.newpipe.extractor.plugin.TagOptionsPage
import org.schabi.newpipe.extractor.plugin.TagOptionsRequest
import org.schabi.newpipe.extractor.plugin.TagPage
import org.schabi.newpipe.extractor.plugin.TagQueryContext

/**
 * SoundCloud identifies genres as primary tags. Expose only the published
 * Discover genre vocabulary, not a complete inventory of user-defined tags.
 * Chart links identify genres; chart tracks are never read or treated as exact matches.
 */
internal class SoundcloudTagProvider(
    private val fetch: () -> String = {
        val response = NewPipe.getDownloader().get(CATALOG_URL)
        if (response.responseCode() !in 200..299 || !isCatalogUrl(response.latestUrl())) {
            throw IOException("SoundCloud genre catalog unavailable")
        }
        response.responseBody()
    }
) : TagCatalogProvider {
    private data class Snapshot(
        val request: TagBrowseRequest,
        val generation: Long,
        val tags: List<TagCatalogEntry>,
        val next: String? = null
    )

    private var snapshot: Snapshot? = null
    private var generation = 0L

    override fun getTagCapabilities(context: TagQueryContext): TagCapabilities = TagCapabilities(
        true,
        false,
        emptyList(),
        emptyList(),
        emptySet(),
        false,
        false
    )

    @Synchronized
    override fun getTags(request: TagBrowseRequest, cursor: String?): TagPage {
        require(request.selections.isEmpty())
        checkNotInterrupted()
        val current = if (cursor == null) {
            snapshot = null
            val tags = parse(fetch()).filter { it.label.contains(request.query.trim(), ignoreCase = true) }
            checkNotInterrupted()
            Snapshot(request, ++generation, tags)
        } else {
            checkNotNull(snapshot).also {
                check(it.request === request && it.next == cursor) { "Stale SoundCloud genre cursor" }
            }
        }
        val start = if (cursor == null) 0 else cursor.substringAfter(':').toInt()
        check(start in 0..current.tags.size)
        val end = minOf(start + request.pageSize, current.tags.size)
        val next = if (end < current.tags.size) current.generation.toString() + ":" + end else null
        checkNotInterrupted()
        snapshot = current.copy(next = next)
        return TagPage(current.tags.subList(start, end), next)
    }

    override fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage {
        throw UnsupportedOperationException("SoundCloud exact tag content is not qualified")
    }

    override fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage {
        throw UnsupportedOperationException("SoundCloud genre facets are not qualified")
    }

    companion object {
        private const val CATALOG_URL = "https://soundcloud.com/discover?lang=en"
        private const val PREFIX = "/discover/sets/trending-by-genre:"
        private const val MAX_DOCUMENT_CHARS = 4_000_000
        private const val MAX_GENRES = 512
        private val GENRE_ID = Regex("[a-z0-9][a-z0-9-]{0,127}")

        private fun checkNotInterrupted() {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("SoundCloud tag session retired")
        }

        private fun safeOrigin(uri: URI): Boolean = uri.scheme == "https" &&
            uri.host in setOf("soundcloud.com", "www.soundcloud.com") &&
            uri.port in setOf(-1, 443) && uri.rawUserInfo == null && uri.rawFragment == null

        internal fun isCatalogUrl(value: String): Boolean = runCatching {
            val uri = URI(value)
            safeOrigin(uri) && uri.rawPath.trimEnd('/') == "/discover" &&
                uri.rawQuery in listOf(null, "lang=en")
        }.getOrDefault(false)

        internal fun parse(html: String): List<TagCatalogEntry> {
            if (html.length > MAX_DOCUMENT_CHARS) throw ParsingException("Oversized SoundCloud genre catalog")
            val doc = Jsoup.parse(html, CATALOG_URL)
            val tags = linkedMapOf<String, TagCatalogEntry>()
            var sectionLevel: Int? = null
            for (element in doc.select("h1,h2,h3,h4,h5,h6,a[href]")) {
                if (element.tagName() != "a") {
                    val level = element.tagName().last().digitToInt()
                    if (element.text().equals("Trending by genre", ignoreCase = true)) {
                        sectionLevel = level
                    } else if (sectionLevel?.let { level <= it } == true) {
                        sectionLevel = null
                    }
                    continue
                }
                if (sectionLevel == null) continue
                val uri = runCatching { URI(CATALOG_URL).resolve(element.attr("href")) }.getOrNull() ?: continue
                if (!safeOrigin(uri) || uri.rawQuery != null || !uri.rawPath.startsWith(PREFIX)) continue
                val id = uri.rawPath.removePrefix(PREFIX)
                if (!id.matches(GENRE_ID) || id == "all-genres") continue
                val label = element.text().trim()
                val tag = runCatching { TagCatalogEntry(id, label, null) }.getOrNull() ?: continue
                tags.putIfAbsent(id, tag)
                if (tags.size > MAX_GENRES) throw ParsingException("Oversized SoundCloud genre vocabulary")
            }
            if (tags.isEmpty()) throw ParsingException("Missing published SoundCloud trending genres")
            return tags.values.toList()
        }
    }
}
