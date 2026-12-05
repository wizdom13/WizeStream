/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download

import org.json.JSONObject

/** Bounded provider tags from the download-time snapshot, not inferred from a renamed file. */
internal object OfflineSourceTags {
    private const val MAX_TAGS = 128
    private const val MAX_TAG_CODE_POINTS = 256
    private const val MAX_BYTES = 32 * 1024

    fun normalize(tags: Sequence<String>): List<String> {
        val result = linkedSetOf<String>()
        var bytes = 0
        for (raw in tags.take(1024)) {
            if (result.size >= MAX_TAGS) break
            val prefixEnd = raw.offsetByCodePoints(0, minOf(MAX_TAG_CODE_POINTS, raw.codePointCount(0, raw.length)))
            val tag = raw.substring(0, prefixEnd).map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
            if (tag.isBlank() || tag in result) continue
            val size = tag.toByteArray(Charsets.UTF_8).size
            if (size > MAX_BYTES - bytes) break
            bytes += size
            result += tag
        }
        return result.toList()
    }

    fun resolve(saved: JSONObject?, legacyTags: String?): List<String> {
        if (saved?.has("tags") == true) {
            // Explicitly empty or malformed cached tags must not resurrect a former record.
            val array = saved.optJSONArray("tags") ?: return emptyList()
            return normalize((0 until minOf(array.length(), 1024)).asSequence().mapNotNull { array.opt(it) as? String })
        }
        return normalize(legacyTags.orEmpty().lineSequence())
    }
}
