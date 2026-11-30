/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

/** Internal identities are never fetched. Adding a feed is always an explicit host action. */
object RssLinks {
    const val BASE_URL = "https://podcasts.wizestream.invalid"
    private const val HOST = "podcasts.wizestream.invalid"

    data class EpisodeTarget(val feedUrl: String, val episodeId: String)

    @JvmStatic
    fun normalizeFeedUrl(value: String): String = normalizeHttpUrl(value).also {
        require(URI(it).host != HOST) { "Enter the podcast's RSS feed URL" }
    }

    @JvmStatic
    fun channelUrl(feedUrl: String): String = "$BASE_URL/feed?url=${encode(normalizeFeedUrl(feedUrl))}"

    @JvmStatic
    fun feedUrl(channelUrl: String): String {
        val query = query(channelUrl, "/feed")
        require(query.keys == setOf("url") || query.keys == setOf("url", "tab")) { "Invalid podcast channel identity" }
        return normalizeFeedUrl(requireNotNull(query["url"]))
    }

    @JvmStatic
    fun episodeUrl(feedUrl: String, episodeId: String): String {
        require(episodeId.isNotBlank() && episodeId.length <= RssLimits.ID_LENGTH) { "Invalid podcast episode ID" }
        return "$BASE_URL/episode?feed=${encode(normalizeFeedUrl(feedUrl))}&id=${encode(episodeId)}"
    }

    @JvmStatic
    fun episodeTarget(url: String): EpisodeTarget {
        val query = query(url, "/episode")
        require(query.keys == setOf("feed", "id")) { "Invalid podcast episode identity" }
        val id = requireNotNull(query["id"])
        require(id.isNotBlank() && id.length <= RssLimits.ID_LENGTH) { "Invalid podcast episode ID" }
        return EpisodeTarget(normalizeFeedUrl(requireNotNull(query["feed"])), id)
    }

    @JvmStatic
    fun isChannelUrl(url: String): Boolean = runCatching { feedUrl(url) }.isSuccess

    @JvmStatic
    fun isEpisodeUrl(url: String): Boolean = runCatching { episodeTarget(url) }.isSuccess

    internal fun tabUrl(feedUrl: String, tab: String): String = "${channelUrl(feedUrl)}&tab=${encode(tab)}"

    internal fun tab(url: String): String? = query(url, "/feed")["tab"]

    internal fun resolveUrl(base: String, value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }?.let {
        runCatching { normalizeHttpUrl(URI(base).resolve(it).toString()) }.getOrNull()
    }

    internal fun normalizeHttpUrl(value: String): String {
        val trimmed = value.trim()
        require(trimmed.isNotEmpty() && trimmed.length <= RssLimits.URL_LENGTH) { "Invalid podcast URL length" }
        require(trimmed.none { it <= ' ' || it == '\u007f' }) { "Invalid characters in podcast URL" }
        val uri = URI(trimmed).normalize()
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        require(scheme == "http" || scheme == "https") { "Podcast URLs must use HTTP or HTTPS" }
        require(uri.rawUserInfo == null && !uri.host.isNullOrEmpty()) { "Podcast URLs must not contain login credentials" }
        require(uri.port == -1 || uri.port in 1..65535) { "Invalid podcast URL port" }
        val host = uri.host.lowercase(Locale.ROOT).let { if (':' in it && !it.startsWith('[')) "[$it]" else it }
        val port = uri.port.takeUnless { it == -1 || (scheme == "http" && it == 80) || (scheme == "https" && it == 443) }
            ?.let { ":$it" }.orEmpty()
        val path = uri.rawPath.orEmpty().ifEmpty { "/" }
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        return URI("$scheme://$host$port$path$query").toASCIIString().also {
            require(it.length <= RssLimits.URL_LENGTH) { "Podcast URL is too long" }
        }
    }

    private fun query(value: String, path: String): Map<String, String> {
        require(value.length <= 8 * (RssLimits.URL_LENGTH + RssLimits.ID_LENGTH)) { "Podcast identity is too long" }
        val uri = URI(value)
        require(uri.scheme == "https" && uri.host == HOST && uri.port == -1 && uri.rawUserInfo == null && uri.path == path && uri.rawFragment == null) {
            "Not a podcast identity"
        }
        val result = linkedMapOf<String, String>()
        requireNotNull(uri.rawQuery).split('&').forEach {
            val parts = it.split('=', limit = 2)
            require(parts.size == 2) { "Invalid podcast identity" }
            val key = URLDecoder.decode(parts[0], "UTF-8")
            require(!result.containsKey(key)) { "Duplicate podcast identity field" }
            result[key] = URLDecoder.decode(parts[1], "UTF-8")
        }
        return result
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
