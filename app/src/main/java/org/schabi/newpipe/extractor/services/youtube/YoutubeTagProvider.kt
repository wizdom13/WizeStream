/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.youtube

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
import org.schabi.newpipe.extractor.plugin.TagCombination
import org.schabi.newpipe.extractor.plugin.TagContentPage
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagOptionsPage
import org.schabi.newpipe.extractor.plugin.TagOptionsRequest
import org.schabi.newpipe.extractor.plugin.TagPage
import org.schabi.newpipe.extractor.plugin.TagQueryContext
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousBackend
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.utils.Utils

/** Explicit native hashtag lookup, not a global catalog or ordinary keyword search. */
internal class YoutubeTagProvider(
    private val serviceId: Int,
    private val directAllowed: () -> Boolean = { !InvidiousBackend.isEnabled() },
    private val fetch: (String, TagQueryContext) -> JsonObject = ::fetchHashtag
) : TagCatalogProvider {
    private data class ContentSnapshot(
        val request: TagContentRequest,
        val generation: Long,
        val items: List<StreamInfoItem>,
        val next: String? = null
    )

    private var snapshot: ContentSnapshot? = null
    private var generation = 0L

    override fun getTagCapabilities(context: TagQueryContext): TagCapabilities {
        val allowed = directAllowed()
        return TagCapabilities(
            allowed,
            allowed,
            emptyList(),
            emptyList(),
            if (allowed) setOf(TagCombination.ANY) else emptySet(),
            false,
            false
        )
    }

    @Synchronized
    override fun getTags(request: TagBrowseRequest, cursor: String?): TagPage {
        require(cursor == null && request.selections.isEmpty())
        requireCurrent()
        if (request.query.isBlank()) return TagPage(emptyList(), null)
        val tag = normalize(request.query)
        val data = load(tag, request.context)
        val confirmed = confirmedTag(data, tag)
        return TagPage(listOf(TagCatalogEntry(confirmed, "#" + confirmed, null)), null)
    }

    @Synchronized
    override fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage {
        require(request.tagIds.size == 1 && request.combination == TagCombination.ANY)
        require(request.excludedTagIds.isEmpty() && request.selections.isEmpty())
        requireCurrent()
        val current = if (cursor == null) {
            snapshot = null
            val tag = normalize(request.tagIds.single())
            val data = load(tag, request.context)
            confirmedTag(data, tag)
            val items = initialVideos(data, serviceId)
            ContentSnapshot(request, ++generation, items)
        } else {
            checkNotNull(snapshot).also {
                check(it.request === request && it.next == cursor) { "Stale YouTube hashtag cursor" }
            }
        }
        val start = if (cursor == null) 0 else cursor.substringAfter(':').toInt()
        check(start in 0..current.items.size)
        val end = minOf(start + request.pageSize, current.items.size)
        val next = if (end < current.items.size) current.generation.toString() + ":" + end else null
        requireCurrent()
        snapshot = current.copy(next = next)
        return TagContentPage(current.items.subList(start, end), emptyList(), next)
    }

    override fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage {
        throw UnsupportedOperationException("YouTube hashtag facets are not qualified")
    }

    private fun requireCurrent() {
        check(directAllowed()) { "Direct YouTube hashtag discovery unavailable for the selected route" }
        if (Thread.currentThread().isInterrupted) throw InterruptedException("YouTube hashtag session retired")
    }

    private fun load(tag: String, context: TagQueryContext): JsonObject {
        requireCurrent()
        val data = fetch(tag, context)
        requireCurrent()
        return data
    }

    companion object {
        private const val ORIGIN = "https://www.youtube.com"
        private const val PREFIX = "/hashtag/"
        private const val MAX_HTML = 5_000_000
        private const val MAX_ITEMS = 300
        private val HASHTAG = Regex("[\\p{L}\\p{M}\\p{N}_]{1,127}")
        private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
        private val ASSIGNMENT = Regex("""^(?:var\s+ytInitialData|window\["ytInitialData"\])\s*=\s*""")

        internal fun normalize(query: String): String {
            val tag = query.trim().removePrefix("#")
            require(tag.matches(HASHTAG)) { "Enter a single hashtag without spaces" }
            return tag
        }

        internal fun matchesUrl(value: String, tag: String): Boolean = runCatching {
            val uri = URI(value)
            uri.scheme == "https" && uri.host == "www.youtube.com" &&
                uri.port in listOf(-1, 443) && uri.rawUserInfo == null &&
                uri.rawFragment == null && uri.rawQuery == null &&
                uri.path.trimEnd('/').equals(PREFIX + tag, ignoreCase = true)
        }.getOrDefault(false)

        private fun fetchHashtag(tag: String, context: TagQueryContext): JsonObject {
            val url = ORIGIN + PREFIX + Utils.encodeUrlUtf8(tag)
            InvidiousBackend.checkRequest(URI(url))
            val response = NewPipe.getDownloader().get(url, context.localization)
            if (response.responseCode() !in 200..299 || !matchesUrl(response.latestUrl(), tag)) {
                throw IOException("YouTube hashtag page unavailable")
            }
            return parseHtml(response.responseBody())
        }

        internal fun parseHtml(html: String): JsonObject {
            if (html.length > MAX_HTML) throw ParsingException("Oversized YouTube hashtag response")
            for (script in Jsoup.parse(html).select("script")) {
                val source = script.data().trim()
                val assignment = ASSIGNMENT.find(source) ?: continue
                val json = source.substring(assignment.range.last + 1).trim().removeSuffix(";").trim()
                return try {
                    JsonParser.`object`().from(json)
                } catch (error: Exception) {
                    throw ParsingException("Invalid YouTube hashtag page data", error)
                }
            }
            throw ParsingException("Missing YouTube hashtag page data")
        }

        private fun obj(parent: JsonObject?, key: String): JsonObject? = parent?.get(key) as? JsonObject

        private fun array(parent: JsonObject?, key: String): List<*> = parent?.get(key) as? List<*> ?: emptyList<Any>()

        private fun text(value: JsonObject?): String {
            if (value == null) return ""
            val simple = value["simpleText"] as? String
            if (simple != null) return simple
            return array(value, "runs").joinToString("") { (it as? JsonObject)?.getString("text", "").orEmpty() }
        }

        internal fun confirmedTag(data: JsonObject, expected: String): String {
            val header = obj(obj(data, "header"), "hashtagHeaderRenderer")
                ?: throw ParsingException("Missing native YouTube hashtag header")
            val label = text(obj(header, "hashtag"))
            if (!label.startsWith("#")) throw ParsingException("Missing YouTube hashtag identity")
            val tag = label.removePrefix("#")
            if (!tag.matches(HASHTAG) || !tag.equals(expected, ignoreCase = true)) {
                throw ParsingException("YouTube hashtag identity changed")
            }
            return tag
        }

        /** Only the selected native hashtag grid. Do not recurse through recommendations,
         * shelves, ordinary search results, or unrelated page metadata. */
        internal fun initialVideos(data: JsonObject, serviceId: Int): List<StreamInfoItem> {
            val browse = obj(obj(data, "contents"), "twoColumnBrowseResultsRenderer")
            val tabs = array(browse, "tabs")
            val tab = tabs.mapNotNull { obj(it as? JsonObject, "tabRenderer") }
                .singleOrNull { it["selected"] == true }
                ?: throw ParsingException("Missing selected YouTube hashtag tab")
            val content = obj(tab, "content")
            val rich = obj(content, "richGridRenderer")
            val legacy = obj(content, "sectionListRenderer")
            val rows = ArrayList<JsonObject>()
            if (rich != null) {
                for (entry in array(rich, "contents")) {
                    val item = obj(obj(entry as? JsonObject, "richItemRenderer"), "content")
                    obj(item, "videoRenderer")?.let(rows::add)
                }
            } else if (legacy != null) {
                for (section in array(legacy, "contents")) {
                    val item = obj(section as? JsonObject, "itemSectionRenderer")
                    for (entry in array(item, "contents")) {
                        val grid = obj(entry as? JsonObject, "gridRenderer") ?: continue
                        for (row in array(grid, "items")) {
                            obj(row as? JsonObject, "gridVideoRenderer")?.let(rows::add)
                        }
                    }
                }
            } else {
                throw ParsingException("Unsupported YouTube hashtag content layout")
            }
            if (rows.size > MAX_ITEMS) throw ParsingException("Oversized YouTube hashtag video list")
            return rows.mapNotNull { video ->
                val id = video.getString("videoId", "")
                if (!id.matches(VIDEO_ID)) return@mapNotNull null
                val extractor = YoutubeStreamInfoItemExtractor(video, null)
                runCatching {
                    if (extractor.isAd || extractor.requiresMembership()) return@mapNotNull null
                    val title = extractor.name
                    if (title.isBlank() || title.length > 512 || title.any(Char::isISOControl)) return@mapNotNull null
                    StreamInfoItem(serviceId, extractor.url, title, extractor.streamType)
                }.getOrNull()
            }.distinctBy { it.url }
        }
    }
}
