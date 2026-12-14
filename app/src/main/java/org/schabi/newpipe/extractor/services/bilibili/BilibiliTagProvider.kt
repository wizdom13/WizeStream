/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.bilibili

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URLEncoder
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCapabilities
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry
import org.schabi.newpipe.extractor.plugin.TagCatalogLimits
import org.schabi.newpipe.extractor.plugin.TagCatalogProvider
import org.schabi.newpipe.extractor.plugin.TagContentPage
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagOptionsPage
import org.schabi.newpipe.extractor.plugin.TagOptionsRequest
import org.schabi.newpipe.extractor.plugin.TagPage
import org.schabi.newpipe.extractor.plugin.TagQueryContext

/** Query-only tag identity candidate. No video-derived tags, catalog sampling or keyword fallback. */
internal class BilibiliTagProvider(
    private val fetch: (String) -> JsonObject = ::fetchTag
) : TagCatalogProvider {
    override fun getTagCapabilities(context: TagQueryContext): TagCapabilities = TagCapabilities(
        true,
        false,
        emptyList(),
        emptyList(),
        emptySet(),
        false,
        false
    )

    override fun getTags(request: TagBrowseRequest, cursor: String?): TagPage {
        require(cursor == null && request.selections.isEmpty())
        checkCurrent()
        if (request.query.isBlank()) return TagPage(emptyList(), null)
        val name = validateName(request.query)
        val response = fetch(name)
        checkCurrent()
        return TagPage(listOf(parseTag(response, name)), null)
    }

    override fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage {
        throw UnsupportedOperationException("BiliBili native tag content is not qualified")
    }

    override fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage {
        throw UnsupportedOperationException("BiliBili tag facets are not qualified")
    }

    companion object {
        private const val ENDPOINT = "https://api.bilibili.com/x/tag/info"
        private const val MAX_BYTES = 128 * 1024
        private const val TIMEOUT_MS = 30_000L
        private val TAG_ID = Regex("[1-9][0-9]{0,18}")

        private fun checkCurrent() {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException("BiliBili tag lookup retired")
        }

        private fun validateName(value: String): String = value.trim().also {
            require(it.isNotBlank() && it.length <= TagCatalogLimits.MAX_QUERY_LENGTH && it.none(Char::isISOControl))
        }

        internal fun lookupUrl(name: String): String = ENDPOINT + "?tag_name=" + URLEncoder.encode(validateName(name), Charsets.UTF_8.name())

        private fun fetchTag(name: String): JsonObject {
            checkCurrent()
            val url = lookupUrl(name)
            val request = Request.newBuilder().get(url).followRedirects(false)
                .automaticLocalizationHeader(false)
                .headers(mapOf("Accept" to listOf("application/json")))
                .build()
            val response = NewPipe.getDownloader().getStreaming(request, TIMEOUT_MS)
            response.use {
                if (it.responseCode() != 200 || it.latestUrl() != url) {
                    throw IOException("BiliBili tag lookup unavailable")
                }
                if ((it.getHeader("Content-Length")?.toLongOrNull() ?: 0) > MAX_BYTES) {
                    throw ParsingException("Oversized BiliBili tag response")
                }
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                val input = it.body()
                while (true) {
                    checkCurrent()
                    val count = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES - output.size() + 1))
                    if (count < 0) break
                    if (count > MAX_BYTES - output.size()) throw ParsingException("Oversized BiliBili tag response")
                    output.write(buffer, 0, count)
                }
                checkCurrent()
                return try {
                    JsonParser.`object`().from(output.toByteArray().toString(Charsets.UTF_8))
                } catch (error: Exception) {
                    throw ParsingException("Invalid BiliBili tag response", error)
                }
            }
        }

        internal fun parseTag(response: JsonObject, expected: String): TagCatalogEntry {
            if ((response["code"] as? Number)?.toString() != "0") {
                throw ParsingException("BiliBili did not confirm the requested tag")
            }
            val data = response["data"] as? JsonObject ?: throw ParsingException("Missing BiliBili tag data")
            val id = (data["tag_id"] as? Number)?.toString()
                ?: throw ParsingException("Missing BiliBili tag identity")
            if (!id.matches(TAG_ID) || id.toLongOrNull() == null) throw ParsingException("Invalid BiliBili tag identity")
            val name = data["tag_name"] as? String ?: throw ParsingException("Missing BiliBili tag label")
            if (!name.equals(expected, ignoreCase = true)) throw ParsingException("BiliBili returned a different tag")
            return try {
                // The provider's atten field counts followers, not matching content.
                TagCatalogEntry(id, name, null)
            } catch (error: IllegalArgumentException) {
                throw ParsingException("Invalid BiliBili tag metadata", error)
            }
        }
    }
}
