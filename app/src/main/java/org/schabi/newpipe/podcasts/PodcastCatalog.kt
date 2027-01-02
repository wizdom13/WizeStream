/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.podcasts

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.services.rss.RssLinks

/** Public directory metadata only. Keep feed matching local. Requests use public IDs or user-approved title searches. */
internal object PodcastCatalog {
    data class Show(
        val country: String,
        val id: Long,
        val feed: String,
        val name: String,
        val artist: String,
        val artistId: Long?,
        val genres: Set<String>
    )

    private const val LIMIT = 3 * 1024 * 1024
    private val markets = Regex("[A-Z]{2}")

    fun rows(data: JsonObject): List<JsonObject> = (data["results"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

    fun show(country: String, row: JsonObject): Show? {
        if (row["kind"] != "podcast") return null
        val id = row["collectionId"]?.toString()?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        val feed = (row["feedUrl"] as? String)?.let { runCatching { RssLinks.normalizeFeedUrl(it) }.getOrNull() } ?: return null
        val title = (row["collectionName"] as? String ?: row["trackName"] as? String)?.trim()?.takeIf(String::isNotBlank) ?: return null
        val genres = (row["genreIds"] as? JsonArray).orEmpty().map { it.toString() }.filter { it != "26" && it.toLongOrNull() != null }.toSet()
        return Show(country, id, feed, title.take(256), (row["artistName"] as? String).orEmpty().take(256), row["artistId"]?.toString()?.toLongOrNull()?.takeIf { it > 0 }, genres)
    }

    fun lookup(country: String, ids: List<Long>, episodes: Boolean = false): List<JsonObject> {
        require(markets.matches(country) && ids.size in 1..100 && ids.all { it > 0 })
        val entity = if (episodes) "podcastEpisode" else "podcast"
        return rows(request("https://itunes.apple.com/lookup?id=${ids.joinToString(",")}&country=$country&entity=$entity&limit=100"))
    }

    fun request(url: String): JsonObject {
        require(
            url.startsWith("https://itunes.apple.com/lookup?") || url.startsWith("https://itunes.apple.com/search?") ||
                url.startsWith("https://rss.marketingtools.apple.com/api/v2/")
        )
        val request = Request.newBuilder().get(url).followRedirects(false).automaticLocalizationHeader(false)
            .headers(mapOf("Accept" to listOf("application/json"))).build()
        NewPipe.getDownloader().getStreaming(request, 15000L).use { response ->
            if (response.responseCode() != 200) throw IOException("Podcast directory unavailable")
            val body = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            val input = response.body()
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
                val count = input.read(buffer)
                if (count < 0) break
                if (count > LIMIT - body.size()) throw IOException("Podcast directory response too large")
                body.write(buffer, 0, count)
            }
            return JsonParser.`object`().from(body.toString("UTF-8"))
        }
    }
}
