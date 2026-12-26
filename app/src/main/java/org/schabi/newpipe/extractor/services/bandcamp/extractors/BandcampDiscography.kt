/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.bandcamp.extractors

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import java.net.URI
import java.net.URISyntaxException
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.InfoItemsCollector
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.MultiInfoItemsCollector
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.services.bandcamp.extractors.streaminfoitem.BandcampDiscographStreamInfoItemExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector

/** Keep successful resolutions local to this extractor. Continuations also work on a fresh extractor. */
internal class BandcampDiscography {
    private data class Release(val band: Long, val id: Long, val type: String)
    private val resolved = mutableMapOf<Release, String>()

    @Throws(ParsingException::class)
    fun tracks(serviceId: Int, artist: String, entries: JsonArray, page: Page?): InfoItemsPage<StreamInfoItem> {
        val collector = StreamInfoItemsCollector(serviceId)
        return collect(artist, entries, "track", page, collector) { row, url ->
            collector.commit(track(row, artist, url))
        }
    }

    @Throws(ParsingException::class)
    fun tab(serviceId: Int, artist: String, entries: JsonArray, type: String, page: Page?): InfoItemsPage<InfoItem> {
        val collector = MultiInfoItemsCollector(serviceId)
        return collect(artist, entries, type, page, collector) { row, url ->
            if (type == "track") {
                collector.commit(track(row, artist, url))
            } else {
                collector.commit(object : BandcampAlbumInfoItemExtractor(row, artist) {
                    override fun getUrl() = url
                })
            }
        }
    }

    private fun track(row: JsonObject, artist: String, url: String) = object : BandcampDiscographStreamInfoItemExtractor(row, artist) {
        override fun getUrl() = url
    }

    private fun <T : InfoItem> collect(
        artist: String,
        entries: JsonArray,
        type: String,
        page: Page?,
        collector: InfoItemsCollector<T, *>,
        commit: (JsonObject, String) -> Unit
    ): InfoItemsPage<T> {
        val offset = if (page == null) {
            0
        } else {
            page.id?.substringAfter("$type:", "")?.toIntOrNull()
                ?.takeIf { page.url == artist && page.id == "$type:$it" && it in 1 until entries.size }
                ?: throw ParsingException("Invalid Bandcamp continuation")
        }
        val seen = mutableSetOf<Release>()
        val failures = mutableListOf<Throwable>()
        var count = 0
        var next: Page? = null
        for ((index, value) in entries.withIndex()) {
            val row = value as? JsonObject ?: continue
            if (row.getString("item_type", "") != type) continue
            val release = Release(row.getLong("band_id"), row.getLong("item_id"), type)
            if (release.band <= 0 || release.id <= 0) {
                if (index >= offset) failures.add(ParsingException("Invalid Bandcamp release ID"))
                continue
            }
            if (!seen.add(release)) continue
            if (index < offset) continue
            if (count == PAGE_SIZE) {
                next = Page(artist, "$type:$index")
                break
            }
            count++
            try {
                val url = resolved.getOrPut(release) {
                    canonical(row.getString("bandcamp_url"), type)
                        ?: canonical(row.getString("url"), type)
                        ?: BandcampTralbumResolver.resolve(release.band, release.id, type)
                }
                commit(row, url)
            } catch (error: BandcampTralbumResolver.RateLimited) {
                failures.add(error)
                break
            } catch (error: ParsingException) {
                failures.add(error)
            }
        }
        return InfoItemsPage(collector.items, next, collector.errors + failures, collector.filteredCount)
    }

    private fun canonical(value: String?, type: String): String? {
        if (value.isNullOrBlank()) return null
        val uri = try {
            URI(value)
        } catch (_: URISyntaxException) {
            return null
        }
        if (uri.scheme !in listOf("https", "http") || uri.userInfo != null || uri.port != -1 ||
            uri.host?.endsWith(".bandcamp.com", ignoreCase = true) != true ||
            !uri.rawPath.orEmpty().matches(Regex("/$type/[A-Za-z0-9_-]+/?"))
        ) {
            return null
        }
        return "https://${uri.host}${uri.rawPath}"
    }

    private companion object {
        const val PAGE_SIZE = 12
    }
}
