// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.extractor.services.peertube

import com.grack.nanojson.JsonObject
import java.net.URI
import kotlin.math.abs

internal object PeertubeImages {
    @JvmStatic
    fun image(entry: JsonObject?, baseUrl: String): String = resolve(entry?.getString("fileUrl"), baseUrl)
        ?: resolve(entry?.getString("path"), baseUrl).orEmpty()

    @JvmStatic
    fun thumbnail(item: JsonObject, baseUrl: String): String = select(item, baseUrl, 280)
        ?: resolve(item.getString("thumbnailPath"), baseUrl)
        ?: resolve(item.getString("previewPath"), baseUrl).orEmpty()

    @JvmStatic
    fun preview(item: JsonObject, baseUrl: String): String = select(item, baseUrl, 850)
        ?: resolve(item.getString("previewPath"), baseUrl)
        ?: resolve(item.getString("thumbnailPath"), baseUrl).orEmpty()

    // PeerTube includes square covers alongside video frames. Prefer a frame near the display size.
    private fun select(item: JsonObject, baseUrl: String, target: Int): String? {
        val candidates = item.getArray("thumbnails").orEmpty().mapNotNull { entry ->
            if (entry !is JsonObject) return@mapNotNull null
            val url = image(entry, baseUrl).ifEmpty { return@mapNotNull null }
            val width = entry.getInt("width", 0)
            val square = entry.getString("aspectRatio") == "1:1" || (width > 0 && width == entry.getInt("height", 0))
            Candidate(url, square, if (width > 0) abs(width - target) else Int.MAX_VALUE)
        }
        return candidates.minWithOrNull(compareBy<Candidate> { it.square }.thenBy { it.distance })?.url
    }

    private data class Candidate(val url: String, val square: Boolean, val distance: Int)

    private fun resolve(value: String?, baseUrl: String): String? {
        if (value.isNullOrBlank()) return null
        return try {
            val uri = URI.create(baseUrl.trimEnd('/') + "/").resolve(value)
            uri.takeIf {
                (it.scheme.equals("https", true) || it.scheme.equals("http", true)) && !it.host.isNullOrBlank() && it.userInfo == null
            }?.toString()
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
