package org.schabi.newpipe.local.radio

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor
import org.schabi.newpipe.player.playqueue.PlayQueueItem

internal data class RadioStation(
    val name: String,
    val url: String,
    val details: String = "",
    val hls: Boolean = false,
    val logoUrl: String? = null,
    val stationId: String = "",
    val country: String = "",
    val language: String = "",
    val genres: String = "",
    val websiteUrl: String? = null,
    val codec: String = "",
    val bitrateKbps: Int = 0,
    val source: DirectStreamDescriptor.Source = DirectStreamDescriptor.Source.UNKNOWN
) {
    fun json(): JSONObject = JSONObject()
        .put("name", name)
        .put("url", url)
        .put("details", details)
        .put("hls", hls)
        .put("logoUrl", logoUrl)
        .put("stationId", stationId)
        .put("country", country)
        .put("language", language)
        .put("genres", RadioStationGenres.forStorage(genres))
        .put("websiteUrl", websiteUrl)
        .put("codec", codec)
        .put("bitrateKbps", bitrateKbps)
        .put("source", source.name)

    fun queueItem(profileId: String): PlayQueueItem = PlayQueueItem.radioStation(name, url, details, hls, logoUrl).apply {
        directStreamDescriptor = DirectStreamDescriptor(
            profileId = profileId,
            source = source,
            sourceName = if (source == DirectStreamDescriptor.Source.RADIO_BROWSER) "Radio Browser" else "",
            sourceUrl = if (source == DirectStreamDescriptor.Source.RADIO_BROWSER) "https://www.radio-browser.info/" else null,
            channelId = stationId,
            country = country,
            language = language,
            genres = genres,
            websiteUrl = websiteUrl,
            codec = codec,
            bitrateKbps = bitrateKbps,
            favoriteUrls = listOf(url)
        )
    }

    companion object {
        fun fromJson(json: JSONObject): RadioStation? {
            val url = secureRadioUrl(json.optString("url")) ?: return null
            val name = json.optString("name").trim().takeIf(String::isNotEmpty) ?: return null
            return RadioStation(
                name, url, json.optString("details"), json.optBoolean("hls"), secureRadioUrl(json.optString("logoUrl")),
                json.optString("stationId").take(256), json.optString("country").take(128),
                json.optString("language").take(256), RadioStationGenres.forStorage(json.optString("genres")),
                secureRadioUrl(json.optString("websiteUrl")), json.optString("codec").take(64),
                json.optInt("bitrateKbps").coerceIn(0, 100_000),
                DirectStreamDescriptor.Source.entries.firstOrNull { it.name == json.optString("source") }
                    ?.takeIf { it == DirectStreamDescriptor.Source.RADIO_BROWSER || it == DirectStreamDescriptor.Source.CUSTOM }
                    ?: DirectStreamDescriptor.Source.UNKNOWN
            )
        }
    }
}

internal fun secureRadioUrl(value: String): String? = value.trim().toHttpUrlOrNull()
    ?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
    ?.newBuilder()?.fragment(null)?.build()?.toString()

internal fun isRadioHls(url: String): Boolean = url.toHttpUrlOrNull()?.encodedPath?.endsWith(".m3u8", ignoreCase = true) == true
