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

    fun types(formats: JsonArray?, adaptive: Boolean): Set<ItagType> = formats.orEmpty().mapNotNullTo(mutableSetOf()) { entry ->
        if (entry !is JsonObject) return@mapNotNullTo null
        val id = entry.getInt("itag", 0)
        if (!ItagItem.isSupported(id) || YoutubeFormatSource.from(entry) == null || !validMetadata(entry)) return@mapNotNullTo null
        ItagItem.getItag(id).itagType.takeIf { (it != ItagType.VIDEO) == adaptive }
    }

    fun complete(data: JsonObject): Boolean {
        if (types(data.getArray("formats"), false).isNotEmpty()) return true
        val tracks = types(data.getArray("adaptiveFormats"), true)
        return ItagType.VIDEO_ONLY in tracks && ItagType.AUDIO in tracks &&
            data.getArray("adaptiveFormats").filterIsInstance<JsonObject>().any {
                it.has("audioSampleRate") && validMetadata(it) && YoutubeFormatSource.from(it) != null &&
                    ItagItem.isSupported(it.getInt("itag")) && ItagItem.getItag(it.getInt("itag")).itagType == ItagType.AUDIO
            }
    }

    @JvmStatic
    fun hasOffer(response: JsonObject?, id: String): Boolean {
        if (response == null || response.getObject("videoDetails").getString("videoId") != id ||
            response.getObject("playabilityStatus").getString("status") != "OK"
        ) {
            return false
        }
        val data = response.getObject("streamingData")
        return !data.getString("serverAbrStreamingUrl").isNullOrBlank() && !data.getArray("adaptiveFormats").isNullOrEmpty()
    }
}
