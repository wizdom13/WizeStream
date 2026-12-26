/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.recommendations

import org.json.JSONArray
import org.json.JSONObject

/** Only store the exact ranking inputs used when the action was taken. */
internal data class ManualWatch(val batch: String, val terms: Set<String>, val channel: String?, val label: String) {
    fun json(id: String): JSONObject = JSONObject()
        .put("id", id).put("batch", batch).put("terms", JSONArray(terms.toList()))
        .put("channel", channel.orEmpty()).put("label", label)

    companion object {
        fun parse(entry: JSONObject, ignored: Set<String>): ManualWatch {
            val values = entry.optJSONArray("terms") ?: JSONArray()
            val terms = (0 until minOf(40, values.length())).map { values.optString(it) }
                .filter { it.length in 3..40 && it !in ignored }.toSet()
            return ManualWatch(
                entry.optString("batch"),
                terms,
                entry.optString("channel").takeIf { it.isNotBlank() },
                entry.optString("label").take(200)
            )
        }
    }
}
