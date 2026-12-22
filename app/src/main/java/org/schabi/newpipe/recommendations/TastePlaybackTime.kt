/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.recommendations

import android.content.Context
import android.content.SharedPreferences
import android.text.format.DateUtils
import androidx.preference.PreferenceManager
import java.time.LocalDate
import org.json.JSONObject
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.StreamTypeUtil

/** Only totals are stored. A session survives pauses but never needs a persistent media ID. */
internal object TastePlaybackTime {
    private const val STORE = "taste_playback_time"
    private const val MAX_SERVICES = 64
    private const val MAX_CHANNELS = 50

    class Session {
        // Accessed on the serial recommendation worker only.
        var counted = false
        var kidsGeneration = 0L
    }

    fun preferences(context: Context): SharedPreferences = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    fun allowed(context: Context, profile: String): Boolean = profile == ProfileManager.getActiveProfileId(context) &&
        !IncognitoMode.isEnabled(context) && !KidsMode.isEnabled(context, profile)

    fun epoch(context: Context, profile: String): Long = preferences(context).getLong("$profile:epoch", 0L)

    @Synchronized
    fun clear(context: Context, profile: String) {
        preferences(context).edit().remove(profile).putLong("$profile:epoch", System.nanoTime()).apply()
    }

    @Synchronized
    fun forgetProfile(context: Context, profile: String) {
        preferences(context).edit().remove(profile).remove("$profile:epoch").apply()
    }

    private fun read(context: Context, profile: String): JSONObject = runCatching {
        JSONObject(preferences(context).getString(profile, "{}").orEmpty())
    }.getOrDefault(JSONObject())

    /** Called through the same profile, generation and privacy guard as watch learning. */
    fun record(context: Context, profile: String, info: StreamInfo, millis: Long, session: Session, capturedEpoch: Long, day: Long) {
        if (millis <= 0 || !allowed(context, profile) || !LocalRecommendations.enabled(context) ||
            LocalRecommendations.setting(context, "paused") ||
            !PreferenceManager.getDefaultSharedPreferences(context).getBoolean(context.getString(R.string.enable_watch_history_key), true)
        ) {
            return
        }
        val kind = if (StreamTypeUtil.isLiveStream(info.streamType)) "live" else "vod"
        val service = info.serviceId.toString()
        val channel = info.uploaderName.orEmpty().trim().take(80)
        // Keep a stable identity without retaining the uploader URL.
        val channelId = info.uploaderUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { java.util.UUID.nameUUIDFromBytes(it.toByteArray()).toString() }
        synchronized(this) {
            if (capturedEpoch != epoch(context, profile) || session.kidsGeneration != KidsMode.generation(context, profile)) return
            val data = read(context, profile)
            if (!data.has("start")) data.put("start", day)
            data.put(kind, data.optLong(kind) + millis)
            if (!session.counted) {
                data.put("$kind-count", data.optLong("$kind-count") + 1)
                session.counted = true
            }
            accumulate(data, "services", service, millis, MAX_SERVICES)
            if (channel.isNotEmpty()) {
                val key = if (channelId == null) "$service:$channel" else "$service:$channelId"
                accumulate(data, "channels", key, millis, MAX_CHANNELS)
                val labels = data.optJSONObject("labels") ?: JSONObject().also { data.put("labels", it) }
                labels.put(key, channel)
                val channels = data.getJSONObject("channels")
                labels.keys().asSequence().filterNot(channels::has).toList().forEach { labels.remove(it) }
            }
            preferences(context).edit().putString(profile, data.toString()).apply()
        }
    }

    private fun accumulate(data: JSONObject, key: String, name: String, millis: Long, limit: Int) {
        val buckets = data.optJSONObject(key) ?: JSONObject().also { data.put(key, it) }
        // Reserve a slot for a newcomer before crediting it. Otherwise every 15 s
        // sample loses to the incumbent minimum and the channel can never grow.
        if (!buckets.has(name) && buckets.length() >= limit) {
            buckets.keys().asSequence().minByOrNull { buckets.optLong(it) }?.let { buckets.remove(it) }
        }
        buckets.put(name, buckets.optLong(name) + millis)
    }

    internal fun averageDaily(millis: Long, firstDay: Long, today: Long): Long = millis / (today - firstDay + 1).coerceAtLeast(1)

    fun summary(context: Context, profile: String): String {
        if (!allowed(context, profile)) return ""
        val data = read(context, profile)
        val total = data.optLong("vod") + data.optLong("live")
        if (total == 0L) return context.getString(R.string.taste_time_empty)
        val today = LocalDate.now().toEpochDay()

        fun duration(ms: Long) = DateUtils.formatElapsedTime(ms / 1000)

        fun average(kind: String): String {
            val count = data.optLong("$kind-count")
            return if (count > 0) duration(data.optLong(kind) / count) else context.getString(R.string.taste_time_none)
        }

        fun breakdown(key: String, title: Int, limit: Int): String {
            val buckets = data.optJSONObject(key) ?: return ""
            val entries = buckets.keys().asSequence().sortedByDescending { buckets.optLong(it) }.take(limit)
            return entries.joinToString("\n", prefix = "\n\n" + context.getString(title) + "\n") { name ->
                val label = if (key == "services") NewPipe.getNameOfService(name.toIntOrNull() ?: -1) else data.optJSONObject("labels")?.optString(name, name.substringAfter(':')) ?: name.substringAfter(':')
                context.getString(R.string.taste_time_entry, label, duration(buckets.optLong(name)))
            }
        }

        return context.getString(
            R.string.taste_time_summary,
            duration(total),
            duration(averageDaily(total, data.optLong("start", today), today)),
            average("vod"),
            average("live")
        ) + breakdown("services", R.string.taste_time_services, MAX_SERVICES) +
            breakdown("channels", R.string.taste_time_channels, 5) + "\n\n" + context.getString(R.string.taste_time_help)
    }
}
