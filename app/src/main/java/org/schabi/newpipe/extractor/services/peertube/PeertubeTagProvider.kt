/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.peertube

import com.grack.nanojson.JsonParser
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCapabilities
import org.schabi.newpipe.extractor.plugin.TagCatalogProvider
import org.schabi.newpipe.extractor.plugin.TagCombination
import org.schabi.newpipe.extractor.plugin.TagContentPage
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagOptionsPage
import org.schabi.newpipe.extractor.plugin.TagOptionsRequest
import org.schabi.newpipe.extractor.plugin.TagPage
import org.schabi.newpipe.extractor.plugin.TagQueryContext
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector

/**
 * Candidate for documented PeerTube exact tag listing. This is not a global tag catalog.
 * Use only the registered instance and the existing managed extractor downloader.
 */
internal class PeertubeTagProvider(
    private val service: StreamingService,
    private val fetch: (String) -> String = { url ->
        val response = NewPipe.getDownloader().get(url)
        if (response.responseCode() !in 200..299) throw IOException("PeerTube tag listing failed")
        response.responseBody()
    }
) : TagCatalogProvider {
    private val instanceUrl = service.baseUrl

    private fun requireCurrentInstance() {
        check(service.baseUrl == instanceUrl) { "PeerTube tag provider instance changed" }
    }

    override fun getTagCapabilities(context: TagQueryContext): TagCapabilities {
        requireCurrentInstance()
        return TagCapabilities(
            false,
            true,
            emptyList(),
            emptyList(),
            setOf(TagCombination.ALL, TagCombination.ANY),
            false,
            false
        )
    }

    override fun getTags(request: TagBrowseRequest, cursor: String?): TagPage = throw UnsupportedOperationException("No verified PeerTube tag catalog")

    override fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage = throw UnsupportedOperationException("No verified PeerTube tag facets")

    override fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage {
        requireCurrentInstance()
        val offset = cursor?.toIntOrNull() ?: if (cursor == null) 0 else throw IllegalArgumentException("Invalid tag cursor")
        val url = requestUrl(instanceUrl, request, offset)
        val response = fetch(url)
        requireCurrentInstance()
        val json = JsonParser.`object`().from(response)
        PeertubeParsingHelper.validate(json)
        val total = json.getLong("total", -1)
        require(total >= 0 && json.has("data"))
        val data = json.getArray("data")
        require(data.size <= request.pageSize)
        val collector = StreamInfoItemsCollector(service.serviceId)
        PeertubeParsingHelper.collectStreamsFrom(collector, json, instanceUrl)
        requireCurrentInstance()
        check(collector.items.size <= request.pageSize)
        val next = offset.toLong() + data.size
        val continuation = if (data.isNotEmpty() && next < total && next <= MAX_OFFSET) next.toString() else null
        return TagContentPage(collector.items, emptyList(), continuation)
    }

    companion object {
        private const val MAX_OFFSET = 50_000

        internal fun requestUrl(baseUrl: String, request: TagContentRequest, offset: Int): String {
            val uri = URI(baseUrl)
            require(
                uri.scheme in listOf("https", "http") && uri.host != null &&
                    uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null
            )
            require(offset in 0..MAX_OFFSET && request.tagIds.size in 1..5)
            require(request.tagIds.all { it.length in 2..30 })
            require(request.excludedTagIds.isEmpty() && request.selections.isEmpty())
            val param = if (request.combination == TagCombination.ALL) "tagsAllOf" else "tagsOneOf"
            val tags = request.tagIds.joinToString("&") { "$param=" + URLEncoder.encode(it, "UTF-8") }
            return baseUrl.trimEnd('/') + "/api/v1/videos?start=$offset&count=${request.pageSize}&privacyOneOf=1&nsfw=false&$tags"
        }
    }
}
