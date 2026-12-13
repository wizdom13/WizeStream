/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.bilibili.extractors

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import org.schabi.newpipe.extractor.exceptions.ParsingException

/** Normalize equivalent field spellings in successful DASH responses, without changing requests. */
object BilibiliDashFields {
    @JvmStatic
    @Throws(ParsingException::class)
    fun mediaUrl(track: JsonObject): String = required(track, "baseUrl", "base_url")

    @JvmStatic
    fun backupUrls(track: JsonObject): JsonArray = track.getArray("backupUrl")
        .takeUnless { it.isEmpty() } ?: track.getArray("backup_url")

    @JvmStatic
    fun segmentBase(track: JsonObject): JsonObject = track.getObject("SegmentBase")
        .takeUnless { it.isEmpty() } ?: track.getObject("segment_base")

    @JvmStatic
    @Throws(ParsingException::class)
    fun initialization(segment: JsonObject): String = required(segment, "Initialization", "initialization")

    @JvmStatic
    @Throws(ParsingException::class)
    fun indexRange(segment: JsonObject): String = required(segment, "indexRange", "index_range")

    @JvmStatic
    fun frameRate(track: JsonObject): String = track.getString("frameRate").orEmpty()
        .ifBlank { track.getString("frame_rate").orEmpty() }

    private fun required(value: JsonObject, first: String, second: String): String {
        return value.getString(first).orEmpty().ifBlank { value.getString(second).orEmpty() }
            .ifBlank { throw ParsingException("Missing BiliBili DASH field: $first") }
    }
}
