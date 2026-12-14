/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.media_ccc

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URI
import org.jsoup.Jsoup
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Request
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

/** The provider's exact public tag page, not a crawl of conferences or individual event tags. */
internal class MediaCCCTagProvider(
    private val serviceId: Int,
    private val fetch: (String) -> String = ::fetchPage
) : TagCatalogProvider {
    private data class Snapshot(
        val request: TagContentRequest,
        val generation: Long,
        val items: List<StreamInfoItem>,
        val next: String? = null
    )

    private var snapshot: Snapshot? = null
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
        require(cursor == null && request.selections.isEmpty())
        checkCurrent()
        if (request.query.isBlank()) return TagPage(emptyList(), null)
        val tag = word(request.query)
        val items = load(tag)
        val entries = if (items.isEmpty()) emptyList() else listOf(TagCatalogEntry(tag, tag, null))
        return TagPage(entries, null)
    }

    @Synchronized
    override fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage {
        require(request.tagIds.size == 1 && request.combination == TagCombination.ANY)
        require(request.excludedTagIds.isEmpty() && request.selections.isEmpty())
        checkCurrent()
        val current = if (cursor == null) {
            snapshot = null
            Snapshot(request, ++generation, load(word(request.tagIds.single())))
        } else {
            checkNotNull(snapshot).also {
                check(it.request === request && it.next == cursor) { "Stale MediaCCC tag cursor" }
            }
        }
        val start = if (cursor == null) 0 else cursor.substringAfter(':').toInt()
        check(start in 0..current.items.size)
        val end = minOf(start + request.pageSize, current.items.size)
        val next = if (end < current.items.size) current.generation.toString() + ":" + end else null
        checkCurrent()
        snapshot = current.copy(next = next)
        return TagContentPage(current.items.subList(start, end), emptyList(), next)
    }

    private fun load(tag: String): List<StreamInfoItem> {
        checkCurrent()
        val items = parse(fetch(tag), tag, serviceId)
        checkCurrent()
        return items
    }

    override fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage {
        throw UnsupportedOperationException("MediaCCC tag facets are not qualified")
    }

    companion object {
        private const val ORIGIN = "https://media.ccc.de"
        private const val MAX_BYTES = 4 * 1024 * 1024
        private const val MAX_EVENTS = 2000
        private val TAG = Regex("[\\p{L}\\p{M}\\p{N}_ -]{1,128}")
        private val SLUG = Regex("[A-Za-z0-9_-]{1,256}")

        private fun checkCurrent() {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException("MediaCCC tag session retired")
        }

        internal fun word(value: String): String = value.trim().also {
            require(it.matches(TAG)) { "Enter one MediaCCC tag" }
        }

        private fun pageUrl(tag: String): String = URI("https", "media.ccc.de", "/tags/" + word(tag), null).toASCIIString()

        private fun fetchPage(tag: String): String {
            val url = pageUrl(tag)
            val request = Request.newBuilder().get(url).followRedirects(false).build()
            val response = NewPipe.getDownloader().getStreaming(request, 30_000L)
            response.use {
                if (it.responseCode() != 200 || !it.latestUrl().isNullOrBlank() && it.latestUrl() != url) {
                    throw IOException("MediaCCC tag page unavailable")
                }
                if ((it.getHeader("Content-Length")?.toLongOrNull() ?: 0) > MAX_BYTES) {
                    throw ParsingException("Oversized MediaCCC tag page")
                }
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                val input = it.body()
                while (true) {
                    checkCurrent()
                    val count = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES - output.size() + 1))
                    if (count < 0) break
                    if (count > MAX_BYTES - output.size()) throw ParsingException("Oversized MediaCCC tag page")
                    output.write(buffer, 0, count)
                }
                return output.toByteArray().toString(Charsets.UTF_8)
            }
        }

        private fun eventUrl(value: String): String? = runCatching {
            val uri = URI(ORIGIN).resolve(value)
            val slug = uri.rawPath.orEmpty().removePrefix("/v/")
            if (uri.scheme != "https" || uri.host != "media.ccc.de" || uri.port !in listOf(-1, 443) ||
                uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null ||
                !uri.rawPath.startsWith("/v/") || !slug.matches(SLUG)
            ) {
                return null
            }
            ORIGIN + "/v/" + slug
        }.getOrNull()

        internal fun parse(html: String, tag: String, serviceId: Int): List<StreamInfoItem> {
            if (html.length > MAX_BYTES) throw ParsingException("Oversized MediaCCC tag page")
            val main = Jsoup.parse(html).selectFirst("main.container-fluid")
                ?: throw ParsingException("Missing MediaCCC tag page")
            if (main.selectFirst("h1")?.text() != "Events for tag \"" + tag + "\"") {
                throw ParsingException("MediaCCC tag page identity changed")
            }
            val list = main.selectFirst(".event-previews") ?: throw ParsingException("Missing MediaCCC tag results")
            val cards = list.select(".event-preview")
            if (cards.size > MAX_EVENTS) throw ParsingException("MediaCCC tag page exceeds preview limit")
            val items = cards.mapNotNull { card ->
                val link = card.selectFirst(".caption h3 a[href]") ?: return@mapNotNull null
                val url = eventUrl(link.attr("href")) ?: return@mapNotNull null
                val preview = card.selectFirst("a.thumbnail-link[href]") ?: return@mapNotNull null
                if (eventUrl(preview.attr("href")) != url) return@mapNotNull null
                val title = link.text().trim()
                if (title.isBlank() || title.length > 512 || title.any(Char::isISOControl)) return@mapNotNull null
                // This is a navigation-only preview. Playback extraction determines actual media type.
                StreamInfoItem(serviceId, url, title, StreamType.NONE)
            }.distinctBy { it.url }
            if (cards.isNotEmpty() && items.isEmpty()) throw ParsingException("Unrecognized MediaCCC event previews")
            if (cards.isEmpty() && list.children().isNotEmpty()) throw ParsingException("Unrecognized MediaCCC tag listing")
            return items
        }
    }
}
