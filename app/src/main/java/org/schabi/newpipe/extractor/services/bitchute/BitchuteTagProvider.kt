/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.bitchute

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import java.io.IOException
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

/** Bounded, provider-published trending hashtags, independent of video metadata. */
internal class BitchuteTagProvider(
    private val fetch: (Int, Int) -> JsonObject = ::fetchTrending
) : TagCatalogProvider {
    private data class Catalog(
        val request: TagBrowseRequest,
        val generation: Long,
        val offset: Int = 0,
        val seen: Set<String> = emptySet(),
        val next: String? = null
    )

    private var catalog: Catalog? = null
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
        val current = if (cursor == null) {
            catalog = null
            Catalog(request, ++generation)
        } else {
            checkNotNull(catalog).also {
                check(it.request === request && it.next == cursor) { "Stale BitChute tag cursor" }
            }
        }
        val seen = current.seen.toMutableSet()
        val entries = ArrayList<TagCatalogEntry>()
        var offset = current.offset
        var exhausted = false
        var calls = 0
        while (entries.size < request.pageSize && offset < MAX_RAW_TAGS && calls < MAX_REQUESTS_PER_PAGE && !exhausted) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("BitChute tag session retired")
            val limit = minOf(RAW_PAGE_SIZE, request.pageSize - entries.size, MAX_RAW_TAGS - offset)
            val rows = parse(fetch(offset, limit), limit)
            if (Thread.currentThread().isInterrupted) throw InterruptedException("BitChute tag session retired")
            calls++
            offset += rows.size
            exhausted = rows.size < limit
            for (tag in rows) {
                if (seen.add(tag.id) && tag.label.contains(request.query.trim(), ignoreCase = true)) {
                    entries.add(tag)
                }
            }
        }
        val next = if (!exhausted && offset < MAX_RAW_TAGS) {
            current.generation.toString() + ":" + offset
        } else {
            null
        }
        catalog = current.copy(offset = offset, seen = seen, next = next)
        return TagPage(entries, next)
    }

    override fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage {
        throw UnsupportedOperationException("BitChute exact hashtag content is not qualified")
    }

    override fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage {
        throw UnsupportedOperationException("BitChute has no qualified hashtag facets")
    }

    companion object {
        private const val ENDPOINT = "https://api.bitchute.com/api/beta9/hashtag/trending/"
        private const val RAW_PAGE_SIZE = 50
        private const val MAX_REQUESTS_PER_PAGE = 4
        private const val MAX_RAW_TAGS = 1000
        private const val MAX_RESPONSE_CHARS = 1_000_000
        private val ID = Regex("[A-Za-z0-9_-]{1,128}")

        private fun fetchTrending(offset: Int, limit: Int): JsonObject {
            val payload = JsonObject().apply {
                put("offset", offset)
                put("limit", limit)
            }
            val response = NewPipe.getDownloader().post(
                ENDPOINT,
                mapOf("Content-Type" to listOf("application/json")),
                JsonWriter.string(payload).toByteArray(Charsets.UTF_8)
            )
            if (response.responseCode() !in 200..299 || response.latestUrl() != ENDPOINT) {
                throw IOException("BitChute trending hashtags unavailable")
            }
            val body = response.responseBody()
            if (body.length > MAX_RESPONSE_CHARS) throw ParsingException("Oversized BitChute hashtag response")
            return try {
                JsonParser.`object`().from(body)
            } catch (error: Exception) {
                throw ParsingException("Invalid BitChute hashtag response", error)
            }
        }

        internal fun parse(response: JsonObject, limit: Int): List<TagCatalogEntry> {
            require(limit in 1..RAW_PAGE_SIZE)
            if (response.has("errors") || response.has("error")) {
                throw ParsingException("BitChute hashtag request rejected")
            }
            val rows = response["hashtags"] as? List<*>
                ?: throw ParsingException("Missing BitChute trending hashtags")
            if (rows.size > limit) throw ParsingException("Oversized BitChute hashtag page")
            return rows.map { value ->
                val row = value as? JsonObject ?: throw ParsingException("Invalid BitChute hashtag entry")
                val id = row["hashtag_id"] as? String ?: row["name"] as? String
                    ?: throw ParsingException("Missing BitChute hashtag identity")
                if (!id.matches(ID)) throw ParsingException("Invalid BitChute hashtag identity")
                // The trending count's scope is not qualified. Never infer global counts.
                TagCatalogEntry(id, id, null)
            }
        }
    }
}
