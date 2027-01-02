/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.podcasts

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Match a feed locally against public shows in a selected storefront. Shared by the show header. */
internal object PodcastDirectory {
    data class Entry(val show: PodcastCatalog.Show, val categories: Set<String>)

    private data class Cached(val time: Long, val entries: List<Entry>)
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val markets = LinkedHashMap<String, Cached>()

    suspend fun entries(country: String): List<Entry> = locks.getOrPut(country) { Mutex() }.withLock {
        val cached = synchronized(markets) { markets[country] }
        if (cached != null && System.currentTimeMillis() - cached.time in 0..900000L) return@withLock cached.entries
        val result = runInterruptible(Dispatchers.IO) {
            runCatching { fetch(country) }.getOrDefault(emptyList())
        }
        if (result.isNotEmpty()) {
            synchronized(markets) {
                markets[country] = Cached(System.currentTimeMillis(), result)
                if (markets.size > PodcastCountries.MAX) markets.remove(markets.keys.first())
            }
        }
        result
    }

    private fun fetch(country: String): List<Entry> {
        require(country.matches(Regex("[A-Z]{2}")))
        val code = country.lowercase(Locale.ROOT)
        val data = PodcastCatalog.request("https://rss.marketingtools.apple.com/api/v2/$code/podcasts/top/100/podcasts.json")
        val feed = data["feed"] as? JsonObject ?: return emptyList()
        val ids = PodcastCatalog.rows(feed).mapNotNull { it["id"]?.toString()?.toLongOrNull()?.takeIf { id -> id > 0 } }.distinct().take(100)
        if (ids.isEmpty()) return emptyList()
        val catalog = PodcastCatalog.lookup(country, ids).mapNotNull { row ->
            val show = PodcastCatalog.show(country, row) ?: return@mapNotNull null
            val genres = (row["genres"] as? JsonArray).orEmpty().filterIsInstance<String>().map { it.lowercase(Locale.ROOT) } - "podcasts"
            Entry(show, genres.toSet())
        }.associateBy { it.show.id }
        return ids.mapNotNull(catalog::get).distinctBy { it.show.feed }
    }
}
