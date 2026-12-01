/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InterruptedIOException
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.ServiceTemporaryBlockedException
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.search.SearchExtractor

/** Directory results remain previews; RSS is fetched only after a user opens a show. */
internal class RssSearchExtractor(service: StreamingService, handler: SearchQueryHandler) : SearchExtractor(service, handler) {
    private val endpoint = RssSearchQueryHandlerFactory.getUrl(handler.searchString, handler.contentFilters, handler.sortFilter)
    private lateinit var initial: InfoItemsPage<InfoItem>

    override fun onFetchPage(downloader: Downloader) {
        val request = Request.newBuilder().get(endpoint).followRedirects(false)
            .automaticLocalizationHeader(false)
            .headers(mapOf("Accept" to listOf("application/json"), "User-Agent" to listOf("WizeStream (https://github.com/wizdom13/WizeStream)")))
            .build()
        val response = try {
            downloader.getStreaming(request, REQUEST_TIMEOUT_MS)
        } catch (_: ReCaptchaException) {
            // The application's downloader maps HTTP 429 to this legacy exception.
            throw ServiceTemporaryBlockedException("Podcast Index's request limit was reached; try again later")
        }
        response.use {
            if (!it.latestUrl().isNullOrBlank() && it.latestUrl() != endpoint) {
                throw ParsingException("Podcast Index redirected its search response")
            }
            when (it.responseCode()) {
                200 -> Unit
                429 -> throw ServiceTemporaryBlockedException("Podcast Index's request limit was reached; try again later")
                else -> throw ExtractionException("Podcast Index search returned HTTP ${it.responseCode()}")
            }
            if ((it.getHeader("Content-Length")?.toLongOrNull() ?: 0) > MAX_RESPONSE_BYTES) {
                throw ParsingException("Podcast Index search response is too large; refine the search")
            }
            val body = readBounded(it.body())
            val json = try {
                JsonParser.`object`().from(body.toString(Charsets.UTF_8))
            } catch (error: Exception) {
                throw ParsingException("Podcast Index returned invalid search data", error)
            }
            initial = parse(json)
        }
    }

    override fun getInitialPageInternal(): InfoItemsPage<InfoItem> {
        assertPageFetched()
        return initial
    }

    override fun getPageInternal(page: Page): InfoItemsPage<InfoItem> = throw ContentNotSupportedException("Podcast Index show search has no additional pages; refine the search")

    private fun parse(json: JsonObject): InfoItemsPage<InfoItem> {
        val rows = json["results"] as? JsonArray ?: throw ParsingException("Podcast Index search results are missing")
        if (rows.size > MAX_RESULTS) throw ParsingException("Podcast Index returned too many shows; refine the search")
        val items = linkedMapOf<String, InfoItem>()
        rows.forEach { row ->
            if (row is JsonObject) item(row)?.let { items.putIfAbsent(it.url, it) }
        }
        if (rows.isNotEmpty() && items.isEmpty()) throw ParsingException("Podcast Index search results contained no usable feeds")
        return InfoItemsPage(items.values.toList(), null, emptyList())
    }

    private fun item(row: JsonObject): ChannelInfoItem? {
        if (row["kind"] != "podcast") return null
        val feed = (row["feedUrl"] as? String)?.let { runCatching { RssLinks.normalizeFeedUrl(it) }.getOrNull() } ?: return null
        val name = sequenceOf("collectionName", "trackName").mapNotNull { row[it] as? String }.map(String::trim).firstOrNull(String::isNotEmpty) ?: return null
        return ChannelInfoItem(serviceId, RssLinks.channelUrl(feed), name.take(RssLimits.TITLE_LENGTH)).apply {
            description = (row["artistName"] as? String).orEmpty().take(RssLimits.TITLE_LENGTH)
            streamCount = (row["trackCount"] as? Number)?.toString()?.toLongOrNull()?.takeIf { it >= 0 } ?: -1
            thumbnailUrl = sequenceOf("artworkUrl600", "artworkUrl100", "artworkUrl60", "artworkUrl30")
                .mapNotNull { row[it] as? String }
                .mapNotNull { runCatching { RssLinks.normalizeHttpUrl(it) }.getOrNull() }.firstOrNull()
        }
    }

    private fun readBounded(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Podcast search was cancelled")
            val count = input.read(buffer, 0, minOf(buffer.size, MAX_RESPONSE_BYTES - output.size() + 1))
            if (count < 0) return output.toByteArray()
            if (count > MAX_RESPONSE_BYTES - output.size()) throw ParsingException("Podcast Index search response is too large; refine the search")
            output.write(buffer, 0, count)
        }
    }

    companion object {
        internal const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        internal const val MAX_RESULTS = 500
        internal const val REQUEST_TIMEOUT_MS = 30_000L
    }
}
