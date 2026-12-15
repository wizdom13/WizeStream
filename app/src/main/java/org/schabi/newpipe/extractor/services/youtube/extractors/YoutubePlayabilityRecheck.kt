package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonObject

internal object YoutubePlayabilityRecheck {
    // The synchronous WEB probe requests metadata only. An OK from that probe
    // cannot supply missing media URLs or turn a reload into playable content.
    @JvmStatic
    fun selectStatus(original: JsonObject, probe: JsonObject, hasMedia: Boolean): JsonObject {
        val status = original.getString("status")
        val reload = (status.equals("ERROR", true) || status.equals("UNPLAYABLE", true)) &&
            original.getString("reason")?.trim().equals("The page needs to be reloaded.", true)
        val checked = probe.getString("status")
        return if (!hasMedia && reload && (checked.isNullOrBlank() || checked.equals("OK", true))) {
            original
        } else {
            probe
        }
    }
}
