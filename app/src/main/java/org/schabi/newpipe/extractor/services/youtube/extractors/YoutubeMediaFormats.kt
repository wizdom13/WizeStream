package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import org.schabi.newpipe.extractor.services.youtube.ItagItem
import org.schabi.newpipe.extractor.services.youtube.ItagItem.ItagType

internal object YoutubeMediaFormats {
    @JvmStatic
    fun validMetadata(format: JsonObject): Boolean {
        for (key in listOf("contentLength", "approxDurationMs")) {
            if (format.has(key) && format.getString(key)?.toLongOrNull() == null) return false
        }
        for (key in listOf("initRange", "indexRange")) {
            if (!format.has(key)) continue
            val range = format.getObject(key)
            for (bound in listOf("start", "end")) {
                if (range.has(bound) && range.getString(bound)?.toIntOrNull() == null) return false
            }
        }
        return !format.has("audioSampleRate") || (format.getString("audioSampleRate")?.toIntOrNull() ?: 0) > 0
    }

    fun types(formats: JsonArray?, adaptive: Boolean, requireSampleRate: Boolean = false): Set<ItagType> = formats.orEmpty().mapNotNullTo(mutableSetOf()) { entry ->
        if (entry !is JsonObject) return@mapNotNullTo null
        val id = entry.getInt("itag", 0)
        if (!ItagItem.isSupported(id) || YoutubeFormatSource.from(entry) == null || !validMetadata(entry)) return@mapNotNullTo null
        val type = ItagItem.getItag(id).itagType
        // Allow incomplete metadata during discovery, but count only buildable audio in a pair.
        if (requireSampleRate && type == ItagType.AUDIO && !entry.has("audioSampleRate")) return@mapNotNullTo null
        type.takeIf { (it != ItagType.VIDEO) == adaptive }
    }

    fun complete(data: JsonObject): Boolean {
        if (types(data.getArray("formats"), false).isNotEmpty()) return true
        return adaptivePair(data)
    }

    fun adaptivePair(vararg sources: JsonObject?): Boolean {
        val tracks = sources.filterNotNull().flatMapTo(mutableSetOf()) {
            types(it.getArray("adaptiveFormats"), adaptive = true, requireSampleRate = true)
        }
        return ItagType.VIDEO_ONLY in tracks && ItagType.AUDIO in tracks
    }

    // A single track can be useful on its own. Look for a complete source only
    // when a client also offered SABR, preserving ordinary and live discovery.
    @JvmStatic
    fun needsConventionalMedia(vararg sources: JsonObject?): Boolean {
        val data = sources.filterNotNull()
        if (data.none { hasSabrData(it) }) return false
        return data.none {
            !it.getString("hlsManifestUrl").isNullOrBlank() || !it.getString("dashManifestUrl").isNullOrBlank() ||
                types(it.getArray("formats"), false).isNotEmpty()
        } && !adaptivePair(*sources)
    }

    private fun hasSabrData(data: JsonObject): Boolean = !data.getString("serverAbrStreamingUrl").isNullOrBlank() &&
        !data.getArray("adaptiveFormats").isNullOrEmpty()

    @JvmStatic
    fun hasOffer(response: JsonObject?, id: String): Boolean {
        if (response == null || response.getObject("videoDetails").getString("videoId") != id ||
            response.getObject("playabilityStatus").getString("status") != "OK"
        ) {
            return false
        }
        return hasSabrData(response.getObject("streamingData"))
    }
}
