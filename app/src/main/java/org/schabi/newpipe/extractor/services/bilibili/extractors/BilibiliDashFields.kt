/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.bilibili.extractors

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.schabi.newpipe.extractor.exceptions.ParsingException

/** Normalize equivalent field spellings in successful DASH responses, without changing requests. */
object BilibiliDashFields {
    @JvmStatic
    @Throws(ParsingException::class)
    fun mediaUrl(track: JsonObject): String = track.getString("baseUrl").orEmpty()
        .ifBlank { track.getString("base_url").orEmpty() }
        .ifBlank { usableBackups(track).firstOrNull() ?: throw ParsingException("Missing BiliBili DASH field: baseUrl") }

    private fun usableBackups(track: JsonObject): List<String> = sequenceOf("backupUrl", "backup_url")
        .flatMap { track.getArray(it).orEmpty().asSequence() }
        .filterIsInstance<String>()
        .filter { value ->
            val url = value.toHttpUrlOrNull()
            url != null && url.isHttps && url.username.isEmpty() && url.password.isEmpty()
        }
        .distinct()
        .toList()

    /** Collecting optional tracks must never prepend them into the provider's primary array. */
    @JvmStatic
    @Throws(ParsingException::class)
    fun audioTracks(dash: JsonObject, includeOptional: Boolean): List<JsonObject> {
        val tracks = buildList<JsonObject> {
            if (includeOptional) {
                dash.getObject("flac").getObject("audio").takeIf { it.isNotEmpty() }?.let { add(it) }
                addAll(dash.getObject("dolby").getArray("audio").filterIsInstance<JsonObject>())
            }
            addAll(dash.getArray("audio").filterIsInstance<JsonObject>())
        }
        val usable = tracks.filter { track ->
            val segment = segmentBase(track)
            !track.getString("codecs").isNullOrBlank() && try {
                mediaUrl(track)
                validRange(initialization(segment)) && validRange(indexRange(segment))
            } catch (_: ParsingException) {
                false
            }
        }
        if (usable.isEmpty() && dash.getArray("audio").isNotEmpty()) throw ParsingException("No usable BiliBili DASH audio track")
        return usable
    }

    private fun validRange(value: String): Boolean {
        val parts = value.split('-', limit = 3)
        if (parts.size != 2) return false
        val start = parts[0].toIntOrNull() ?: return false
        val end = parts[1].toIntOrNull() ?: return false
        return start >= 0 && end >= start
    }

    @JvmStatic
    fun backupUrls(track: JsonObject): JsonArray {
        val urls = usableBackups(track)
        val primary = track.getString("baseUrl").orEmpty().ifBlank { track.getString("base_url").orEmpty() }
            .ifBlank { urls.firstOrNull().orEmpty() }
        return JsonArray().apply { addAll(urls.filterNot { it == primary }) }
    }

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
