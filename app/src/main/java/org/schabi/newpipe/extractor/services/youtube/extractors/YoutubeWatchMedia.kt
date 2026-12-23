/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonParserException
import java.net.URI
import java.util.function.Consumer
import org.jsoup.Jsoup
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.YoutubeProducerMedia
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousBackend

/** Optional public watch-page metadata. Never execute scripts or import session credentials. */
internal object YoutubeWatchMedia {
    private val assignment = Regex("""^\s*(?:var\s+)?ytInitialPlayerResponse\s*=\s*""")

    @JvmStatic
    fun fetch(downloader: Downloader, locale: Localization, country: ContentCountry, id: String, report: Consumer<String>): JsonObject? {
        if (!ServiceList.YouTube.tokens.isNullOrBlank() || InvidiousBackend.isEnabled() ||
            !id.matches(Regex("[A-Za-z0-9_-]{11}")) || Thread.currentThread().isInterrupted
        ) {
            return null
        }
        try {
            val url = "https://www.youtube.com/watch?v=$id"
            val page = downloader.getStreaming(url, emptyMap(), locale, 5000L).use { response ->
                if (response.responseCode() != 200 || response.latestUrl()?.let { it != url } == true) {
                    report.accept("http=${response.responseCode()} or redirect")
                    return null
                }
                val reader = response.body().bufferedReader()
                val text = StringBuilder()
                val buffer = CharArray(8192)
                while (text.length < 2 * 1024 * 1024) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    text.append(buffer, 0, count)
                }
                text.toString()
            }
            report.accept("missing player JSON")
            for (script in Jsoup.parse(page, url).select("script:not([src])")) {
                if (!assignment.containsMatchIn(script.data())) continue
                return parse(script.data(), id, report) {
                    if (!ServiceList.YouTube.tokens.isNullOrBlank() || InvidiousBackend.isEnabled()) return@parse null
                    YoutubeProducerMedia.fetch(downloader, locale, country, id)
                }
            }
        } catch (error: Exception) {
            // Preserve the selected response when the optional page cannot be read.
            report.accept(error.javaClass.simpleName)
        }
        return null
    }

    fun parse(
        script: String,
        id: String,
        report: Consumer<String> = Consumer {},
        producer: () -> JsonObject? = { null }
    ): JsonObject? {
        val start = assignment.find(script)?.range?.last ?: return null
        val json = playerObject(script, start + 1)
        if (json == null) {
            report.accept("incomplete player JSON")
            return null
        }
        val response = try {
            JsonParser.`object`().from(json)
        } catch (_: JsonParserException) {
            report.accept("malformed player JSON")
            return null
        }
        // Require positive public playability on the watch page as well as the fallback.
        // Only a matching SABR offer with no complete conventional source gets one extra call.
        val offered = YoutubeMediaFormats.hasOffer(response, id)
        val media = conventional(response, id, report)
        if (media != null || !offered || !eligible(response, id)) return media
        val alternate = producer() ?: return null
        return conventional(alternate, id) { report.accept("producer $it") }
    }

    private fun eligible(response: JsonObject, id: String): Boolean {
        val details = response.getObject("videoDetails")
        val status = response.getObject("playabilityStatus")
        val data = response.getObject("streamingData")
        return details.getString("videoId") == id && !details.getBoolean("isLiveContent") && !details.getBoolean("isLive") &&
            !details.getBoolean("isUpcoming") && !details.getBoolean("isPostLiveDvr") && !details.getBoolean("isPrivate") &&
            status.getString("status") == "OK" && !status.has("liveStreamability") && !data.has("drmFamilies") &&
            listOf("formats", "adaptiveFormats").none { key ->
                data.getArray(key).filterIsInstance<JsonObject>().any { it.has("drmFamilies") || it.has("drmTrackType") }
            }
    }

    private fun conventional(response: JsonObject, id: String, report: Consumer<String>): JsonObject? {
        if (!eligible(response, id)) {
            report.accept("unavailable or mismatched")
            return null
        }
        val data = response.getObject("streamingData")
        for (key in listOf("formats", "adaptiveFormats")) {
            data.getArray(key)?.removeAll { entry ->
                entry !is JsonObject ||
                    !trusted(entry.getString("url")) || !YoutubeMediaFormats.validMetadata(entry)
            }
        }
        for (key in listOf("hlsManifestUrl", "dashManifestUrl")) {
            if (!trusted(data.getString(key))) data.remove(key)
        }
        val complete = YoutubeMediaFormats.complete(data) || data.has("hlsManifestUrl")
        val direct = data.getArray("formats").size + data.getArray("adaptiveFormats").size
        val manifests = "hls=${data.has("hlsManifestUrl")}, dash=${data.has("dashManifestUrl")}"
        report.accept("direct=$direct, $manifests, sabr=${data.has("serverAbrStreamingUrl")}")
        return response.takeIf { complete }
    }

    // The same script can include more statements. Only the assigned JSON is data.
    private fun playerObject(script: String, start: Int): String? {
        if (script.getOrNull(start) != '{') return null
        var depth = 0
        var quoted = false
        var escaped = false
        for (index in start until script.length) {
            val char = script[index]
            if (quoted) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> quoted = false
                }
            } else {
                when (char) {
                    '"' -> quoted = true
                    '{' -> depth++
                    '}' -> if (--depth == 0) return script.substring(start, index + 1)
                }
            }
        }
        return null
    }

    private fun trusted(url: String?): Boolean {
        if (url == null) return false
        val uri = runCatching { URI.create(url) }.getOrNull() ?: return false
        return uri.scheme == "https" && uri.userInfo == null && uri.port == -1 && uri.host?.endsWith(".googlevideo.com") == true
    }
}
