package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject

internal object YoutubePlayabilityRecheck {
    // The reload may originate in WEB after Android returned an unavailable response
    // with SABR entries but no conventional URLs.
    @JvmStatic
    fun shouldRequestMedia(original: JsonObject, sabrOnly: Boolean): Boolean {
        if (isReload(original)) return true
        if (sabrOnly && original.getString("status").equals("OK", true)) return true
        return sabrOnly && original.getString("status").equals("UNPLAYABLE", true) &&
            original.getString("reason")?.trim()?.removeSuffix(".").equals("This video is not available", true)
    }

    @JvmStatic
    fun replaceAndroid(current: JsonObject?, candidate: JsonObject, videoId: String): Boolean {
        if (candidate.getObject("videoDetails").getString("videoId") != videoId) return false
        if (current == null || current.getObject("videoDetails").getString("videoId") != videoId) return true
        if (canRecover(candidate, videoId)) {
            return !YoutubeMediaFormats.complete(current.getObject("streamingData")) ||
                YoutubeMediaFormats.complete(candidate.getObject("streamingData"))
        }
        // Never trade usable progressive media for an unverified manifest or an error.
        if (canRecover(current, videoId)) return false
        val data = candidate.getObject("streamingData")
        return candidate.getObject("playabilityStatus").getString("status") == "OK" &&
            (!data.getString("hlsManifestUrl").isNullOrBlank() || !data.getString("dashManifestUrl").isNullOrBlank())
    }

    @JvmStatic
    fun hasSabrOffer(videoId: String, vararg responses: JsonObject?): Boolean = responses.any {
        YoutubeMediaFormats.hasOffer(it, videoId)
    }

    @JvmStatic
    fun isReload(original: JsonObject): Boolean {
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
        return hasNativeFormats(data.getArray("formats"), false) ||
            hasNativeFormats(data.getArray("adaptiveFormats"), true)
    }

    // Mirror getStreamsFromStreamingDataKey. A URL the stream builders will discard
    // must not suppress the remaining playback and download candidates.
    @JvmStatic
    fun hasNativeFormats(formats: JsonArray?, adaptive: Boolean): Boolean = YoutubeMediaFormats.types(formats, adaptive).isNotEmpty()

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
