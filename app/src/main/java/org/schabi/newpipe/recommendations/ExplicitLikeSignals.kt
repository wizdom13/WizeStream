/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.recommendations

import android.content.SharedPreferences
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.stream.StreamInfo

/**
 * Original explicit contributions follow saved likes, not the model's bounded recent-ID cache.
 * Each record is bounded. Rebuild only on an explicit like/unlike, on the recommendation worker;
 * routine playback/ranking still reads the small model. No file URI or filename is stored here.
 */
internal object ExplicitLikeSignals {
    private const val RECORD_PREFIX = "like_signal:"
    private const val LEGACY = "legacy_like_signals"
    private const val MAX_RECORD_BYTES = 64 * 1024

    data class Update(
        val weights: Map<String, Double>,
        val channels: Map<String, Double>,
        val labels: Map<String, String>,
        val persist: (SharedPreferences.Editor) -> Unit
    )

    fun isStorageKey(profilePrefix: String, key: String): Boolean = key.startsWith(profilePrefix + RECORD_PREFIX) || key == profilePrefix + LEGACY

    fun reset(preferences: SharedPreferences, editor: SharedPreferences.Editor, profileId: String) {
        preferences.all.keys.filter { isStorageKey("$profileId:", it) }.forEach(editor::remove)
    }

    fun update(
        preferences: SharedPreferences,
        profileId: String,
        info: StreamInfo,
        liked: Boolean,
        ignored: Set<String>,
        previousWeights: Map<String, Double>,
        previousChannels: Map<String, Double>,
        previousLabels: Map<String, String>,
        previousLiked: Set<String>
    ): Update? {
        val id = "${info.serviceId}:${info.url}"
        if (id.length > 8220) return null
        val prefix = "$profileId:$RECORD_PREFIX"
        val recordKey = prefix + digest(id)
        val records = preferences.all.asSequence().filter { it.key.startsWith(prefix) }
            .mapNotNull { (key, value) -> parse(value as? String)?.takeIf { key == prefix + digest(it.id) } }
            .associateByTo(linkedMapOf(), Snapshot::id)
        val legacyKey = "$profileId:$LEGACY"
        val legacy = runCatching { JSONObject(preferences.getString(legacyKey, null) ?: "") }.getOrNull()
            ?: if (records.isEmpty()) {
                JSONObject().put("weights", JSONObject(previousWeights)).put("channels", JSONObject(previousChannels))
                    .put("labels", JSONObject(previousLabels)).put("liked", JSONArray(previousLiked.toList()))
            } else {
                // A missing/corrupt legacy block must not count the durable records twice.
                JSONObject()
            }
        val legacyIds = legacy.optJSONArray("liked")?.let { array ->
            (0 until minOf(array.length(), 200)).mapTo(linkedSetOf()) { array.getString(it) }
        } ?: linkedSetOf()
        val legacyWeights = numbers(legacy.optJSONObject("weights"), 200)
        val legacyChannels = numbers(legacy.optJSONObject("channels"), 100)
        val labels = linkedMapOf<String, String>()
        legacy.optJSONObject("labels")?.let { values ->
            values.keys().asSequence().take(200).forEach { labels[it] = values.optString(it).take(200) }
        }

        val snapshot = if (liked) {
            if (id in records || id in legacyIds) return null
            Snapshot.from(info).also { records[id] = it }
        } else {
            if (records.remove(id) == null) {
                if (!legacyIds.remove(id)) return null
                // Older releases did not retain a per-like snapshot. Preserve their existing
                // reversal behavior; never manufacture lost pre-upgrade training records.
                val previous = Snapshot.from(info)
                previous.terms.forEach { subtract(legacyWeights, it, 4.0) }
                previous.channel?.let { subtract(legacyChannels, it, 3.0) }
            }
            null
        }
        val weights = legacyWeights.toMutableMap()
        val channels = legacyChannels.toMutableMap()
        records.values.forEach { saved ->
            saved.terms.forEach { term -> weights[term] = (weights[term] ?: 0.0) + 4.0 }
            saved.channel?.let { channel ->
                channels[channel] = (channels[channel] ?: 0.0) + 3.0
                if (saved.label.isNotEmpty()) labels[channel] = saved.label
            }
        }
        weights.keys.removeAll { it.substringAfter(':') in ignored }
        legacy.put("weights", JSONObject(legacyWeights)).put("channels", JSONObject(legacyChannels))
            .put("liked", JSONArray(legacyIds.toList()))
        val encoded = snapshot?.json()?.toString()
        require(encoded == null || encoded.toByteArray().size <= MAX_RECORD_BYTES)
        return Update(weights, channels, labels) { editor ->
            if (encoded == null) editor.remove(recordKey) else editor.putString(recordKey, encoded)
            editor.putString(legacyKey, legacy.toString())
        }
    }

    private data class Snapshot(val id: String, val terms: Set<String>, val channel: String?, val label: String) {
        fun json(): JSONObject = JSONObject().put("id", id).put("terms", JSONArray(terms.toList()))
            .put("channel", channel).put("label", label)

        companion object {
            fun from(info: StreamInfo): Snapshot = Snapshot(
                "${info.serviceId}:${info.url}",
                LocalRecommendations.tokens("${info.name} ${info.uploaderName}").mapTo(linkedSetOf()) { "${info.serviceId}:$it" },
                LocalRecommendations.channelId(info.serviceId, info.uploaderUrl, info.uploaderName),
                info.uploaderName.orEmpty().take(200)
            )
        }
    }

    private fun parse(value: String?): Snapshot? = runCatching {
        if (value == null || value.toByteArray().size > MAX_RECORD_BYTES) return null
        val json = JSONObject(value)
        val id = json.getString("id")
        if (id.length > 8220) return null
        val terms = json.getJSONArray("terms")
        if (terms.length() > 40) return null
        Snapshot(
            id,
            (0 until terms.length()).mapTo(linkedSetOf()) { terms.getString(it).also { term -> require(term.length <= 64) } },
            json.optString("channel").takeIf { it.isNotEmpty() }?.also { require(it.length <= 2064) },
            json.optString("label").take(200)
        )
    }.getOrNull()

    private fun numbers(json: JSONObject?, maximum: Int): MutableMap<String, Double> = linkedMapOf<String, Double>().apply {
        if (json != null) {
            json.keys().asSequence().take(maximum).forEach { key ->
                json.optDouble(key, 0.0).takeIf { it.isFinite() && it > 0 }?.let { put(key, it) }
            }
        }
    }

    private fun subtract(values: MutableMap<String, Double>, key: String, amount: Double) {
        val remaining = (values[key] ?: 0.0) - amount
        if (remaining <= 0) values.remove(key) else values[key] = remaining
    }

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }
}
