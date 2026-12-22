package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonObject
import org.schabi.newpipe.extractor.services.youtube.ItagItem

internal object YoutubePlayabilityRecheck {
    // The reload may originate in WEB after Android returned an unavailable response
    // with SABR entries but no conventional URLs.
    @JvmStatic
    fun shouldRequestMedia(original: JsonObject, sabrOnly: Boolean): Boolean {
        if (isReload(original)) return true
        return sabrOnly && original.getString("status").equals("UNPLAYABLE", true) &&
            original.getString("reason")?.trim()?.removeSuffix(".").equals("This video is not available", true)
    }

    private fun isReload(original: JsonObject): Boolean {
        val status = original.getString("status")
        return (status.equals("ERROR", true) || status.equals("UNPLAYABLE", true)) &&
            original.getString("reason")?.trim().equals("The page needs to be reloaded.", true)
    }

    @JvmStatic
    fun canRecover(response: JsonObject, videoId: String): Boolean {
        if (!response.getObject("playabilityStatus").getString("status").equals("OK", true) ||
            response.getObject("videoDetails").getString("videoId") != videoId
        ) {
            return false
        }
        val data = response.getObject("streamingData")
        return listOf("formats", "adaptiveFormats").any { key ->
            data.getArray(key).orEmpty().any { entry ->
                entry is JsonObject && ItagItem.isSupported(entry.getInt("itag", 0)) && YoutubeFormatSource.from(entry) != null
            }
        }
    }

    // An OK status without usable media must still trigger the bounded extraction retry.
    @JvmStatic
    fun selectStatus(original: JsonObject, probe: JsonObject, hasMedia: Boolean): JsonObject {
        val reload = isReload(original)
        val checked = probe.getString("status")
        return if (!hasMedia && reload && (checked.isNullOrBlank() || checked.equals("OK", true))) {
            original
        } else {
            probe
        }
    }
}
