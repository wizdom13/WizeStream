/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.youtube

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import java.io.ByteArrayOutputStream
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

/** One optional conventional media request for an already playable public video.
 * Client profile from yt-dlp's YouTube extractor (2026.12.12, youtube/_base.py).
 */
internal object YoutubeProducerMedia {
    const val CLIENT = "IOS_PRODUCER"
    private const val VERSION = "0.147.945"
    const val USER_AGENT = "com.google.ios.youtubeproducer/$VERSION (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    private const val MAX_BYTES = 2 * 1024 * 1024
    private const val ENDPOINT = YoutubeParsingHelper.YOUTUBEI_V1_URL + "player?" + YoutubeParsingHelper.DISABLE_PRETTY_PRINT_PARAMETER

    fun fetch(downloader: Downloader, locale: Localization, country: ContentCountry, id: String): JsonObject? {
        if (Thread.currentThread().isInterrupted) return null
        val client = JsonObject().apply {
            put("clientName", CLIENT)
            put("clientVersion", VERSION)
            put("deviceMake", "Apple")
            put("deviceModel", "iPhone16,2")
            put("osName", "iPhone")
            put("osVersion", "18.3.2.22D82")
            put("hl", locale.languageCode)
            put("gl", country.countryCode)
        }
        val body = JsonObject().apply {
            put("context", JsonObject().apply { put("client", client) })
            put("videoId", id)
        }
        val request = Request.newBuilder().post(ENDPOINT, JsonWriter.string(body).encodeToByteArray())
            .localization(locale)
            .followRedirects(false)
            .setHeader("Content-Type", "application/json")
            .setHeader("User-Agent", USER_AGENT)
            .setHeader("X-YouTube-Client-Name", "92")
            .setHeader("X-YouTube-Client-Version", VERSION)
            .build()
        downloader.getStreaming(request, 5000L).use { response ->
            if (response.responseCode() != 200 || response.latestUrl()?.let { it != ENDPOINT } == true) return null
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (!Thread.currentThread().isInterrupted) {
                val count = response.body().read(buffer)
                if (count < 0) return JsonParser.`object`().from(bytes.toString("UTF-8"))
                if (bytes.size() + count > MAX_BYTES) return null
                bytes.write(buffer, 0, count)
            }
        }
        return null
    }
}
