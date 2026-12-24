// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.recommendations

import android.content.Context
import androidx.preference.PreferenceManager
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.pow
import org.json.JSONObject
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.local.tags.TagCollector
import org.schabi.newpipe.local.tags.TagIndexDatabase
import org.schabi.newpipe.local.tags.VideoTag

/** Only bounded playback weights live in the recommendation model. Labels and
 * associations come from the current profile's removable local index on each read.
 */
internal object YoutubeTagTaste {
    private val page = Regex("""https://www\.youtube\.com/watch\?v=([a-zA-Z0-9_-]{11})""")
    private val separators = Regex("[^\\p{L}\\p{N}]+")
    private const val HALF_LIFE_DAYS = 14.0
    private const val MAX_POINTS = 8.0
    private const val MAX_TAGS = 40

    internal data class Signal(val points: Double, val day: Long) {
        fun weight(today: Long): Double = points * 0.5.pow((today - day).coerceAtLeast(0) / HALF_LIFE_DAYS)
    }

    data class Matches(
        val interests: List<String> = emptyList(),
        val byUrl: Map<String, Set<String>> = emptyMap(),
        val boosts: Map<String, Double> = emptyMap()
    )

    fun available(context: Context): Boolean = LocalRecommendations.enabled(context) &&
        PreferenceManager.getDefaultSharedPreferences(context).getBoolean(context.getString(R.string.enable_watch_history_key), true) &&
        TagCollector.capture(context, 0) != null

    fun learn(context: Context, info: StreamInfo, seconds: Long, multiplier: Double, signals: MutableMap<String, Signal>) {
        if (seconds <= 0 || info.serviceId != 0 || info.streamType != StreamType.VIDEO_STREAM ||
            info.privacy != StreamExtractor.Privacy.PUBLIC || info.requiresMembership() ||
            info.ageLimit != StreamExtractor.NO_AGE_LIMIT || !page.matches(info.url) || !available(context)
        ) {
            return
        }
        val today = LocalDate.now().toEpochDay()
        val previous = signals[info.url]?.weight(today) ?: 0.0
        val played = seconds.coerceAtMost(60).toDouble()
        val completion = if (info.duration > 0) (played / info.duration).coerceAtMost(1.0) else 0.0
        val points = previous + multiplier * (played / 60.0 + 2 * completion)
        signals[info.url] = Signal(points.coerceAtMost(MAX_POINTS), today)
    }

    fun read(json: JSONObject, watched: Set<String>): MutableMap<String, Signal> {
        val saved = json.optJSONObject("tagEngagement") ?: return linkedMapOf()
        val signals = linkedMapOf<String, Signal>()
        for (key in watched) {
            if (!key.startsWith("0:")) continue
            val url = key.substring(2)
            val entry = saved.optJSONObject(url) ?: continue
            val points = entry.optDouble("points")
            val day = entry.optLong("day")
            if (points in 0.0..MAX_POINTS && day > 0) signals[url] = Signal(points, day)
        }
        return signals
    }

    fun save(signals: Map<String, Signal>, watched: Set<String>): JSONObject {
        val json = JSONObject()
        for ((url, signal) in signals) {
            if ("0:$url" in watched) json.put(url, JSONObject().put("points", signal.points).put("day", signal.day))
        }
        return json
    }

    /** Run on the recommendation IO worker. Missing or inaccessible observations
     * must leave the ordinary title and channel ranking usable.
     */
    fun load(
        context: Context,
        profile: String,
        signals: Map<String, Signal>,
        liked: Set<String>,
        ignored: Set<String>,
        candidates: List<StreamInfoItem>
    ): Matches {
        if (signals.isEmpty() || !available(context)) return Matches()
        val admission = TagCollector.capture(context, 0) ?: return Matches()
        val scope = admission.scope
        if (profile != scope.profileId) return Matches()
        val ids = (signals.keys + candidates.map { it.url }).mapNotNull { page.matchEntire(it)?.groupValues?.get(1) }
        if (ids.isEmpty()) return Matches()
        val rows = try {
            TagIndexDatabase.get(context).observations().videoTags(
                profile,
                scope.serviceKey,
                scope.instanceKey,
                ids,
                System.currentTimeMillis() - TimeUnit.DAYS.toMillis(180)
            )
        } catch (_: Exception) {
            return Matches()
        }
        val hidden = LocalRecommendations.topics(context).lowercase(Locale.ROOT).split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        val excluded = context.getSharedPreferences(LocalRecommendations.PREFERENCES, Context.MODE_PRIVATE)
            .getStringSet("$profile:excluded", emptySet()).orEmpty()
        val visible = rows.filterNot { row ->
            row.tagKey in ignored || hidden.any(row.tagKey::contains) || "0:${row.contentUrl}" in excluded
        }
        val result = score(visible, signals, liked, candidates, LocalDate.now().toEpochDay())
        return if (IncognitoMode.isPublicSessionCurrent(context, admission.ticket) && scope.isCurrent(context) && available(context)) result else Matches()
    }

    fun score(
        rows: List<VideoTag>,
        signals: Map<String, Signal>,
        liked: Set<String>,
        candidates: List<StreamInfoItem>,
        today: Long
    ): Matches {
        val labels = mutableMapOf<String, String>()
        val weights = mutableMapOf<String, Double>()
        val indexed = rows.groupBy { it.contentUrl }
        for ((url, signal) in signals) {
            val weight = signal.weight(today) * if ("0:$url" in liked) 1.5 else 1.0
            if (weight < 0.05) continue
            for (tag in indexed[url].orEmpty()) {
                labels.putIfAbsent(tag.tagKey, tag.label)
                weights[tag.tagKey] = weights.getOrDefault(tag.tagKey, 0.0) + weight
            }
        }
        val top = weights.keys.sortedByDescending { weights[it] }.take(MAX_TAGS)
        if (top.isEmpty()) return Matches()
        val phrases = top.associateWith { words(it) }
        val byUrl = mutableMapOf<String, Set<String>>()
        val boosts = mutableMapOf<String, Double>()
        for (item in candidates) {
            val keys = indexed[item.url].orEmpty().map { it.tagKey }.toSet()
            val text = fields(item)
            val matches = top.filter { it in keys || matches(text, phrases.getValue(it)) }
            if (matches.isEmpty()) continue
            byUrl[item.url] = matches.toSet()
            boosts[item.url] = matches.take(3).sumOf { weights.getValue(it) }.coerceAtMost(MAX_POINTS)
        }
        return Matches(top.take(6).map { labels.getValue(it) }, byUrl, boosts)
    }

    private fun words(value: String) = value.lowercase(Locale.ROOT).replace(separators, " ").trim()

    private fun fields(item: StreamInfoItem) = listOf(" ${words(item.name)} ", " ${words(item.uploaderName.orEmpty())} ")

    private fun matches(fields: List<String>, phrase: String): Boolean = phrase.isNotEmpty() && fields.any { " $phrase " in it }

    fun matchesText(item: StreamInfoItem, interest: String): Boolean = matches(fields(item), words(interest))
}
