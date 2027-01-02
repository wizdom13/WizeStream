/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.podcasts

import com.grack.nanojson.JsonObject
import java.util.Locale

/** Chart rows hold directory IDs only. Resolve a publisher feed when someone opens a result. */
internal object PodcastCharts {
    data class Row(val title: String, val artist: String, val link: ApplePodcastLinks.Link)

    private data class Cached(val time: Long, val rows: List<Row>)
    private val recent = LinkedHashMap<String, Cached>()

    fun load(country: String, episodes: Boolean, count: Int = 10): List<Row> {
        require(country.matches(Regex("[A-Z]{2}")) && count in setOf(10, 100))
        val content = if (episodes) "podcast-episodes" else "podcasts"
        val market = country.lowercase(Locale.ROOT)
        val url = "https://rss.marketingtools.apple.com/api/v2/$market/podcasts/top/$count/$content.json"
        synchronized(recent) {
            recent[url]?.let { if (System.currentTimeMillis() - it.time in 0..900000L) return it.rows }
        }
        val rows = parse(country, episodes, PodcastCatalog.request(url))
        if (rows.isNotEmpty()) {
            synchronized(recent) {
                recent[url] = Cached(System.currentTimeMillis(), rows)
                if (recent.size > 20) recent.remove(recent.keys.first())
            }
        }
        return rows
    }

    internal fun parse(country: String, episodes: Boolean, data: JsonObject): List<Row> {
        val feed = data["feed"] as? JsonObject ?: return emptyList()
        return PodcastCatalog.rows(feed).mapNotNull { row ->
            val link = (row["url"] as? String)?.let(ApplePodcastLinks::parse) ?: return@mapNotNull null
            if (link.country != country || (link.episodeId != null) != episodes) return@mapNotNull null
            if (row["id"].toString() != (link.episodeId ?: link.showId).toString()) return@mapNotNull null
            val title = (row["name"] as? String)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            Row(title.take(256), (row["artistName"] as? String).orEmpty().take(256), link)
        }.distinctBy { it.link }.take(100)
    }
}
