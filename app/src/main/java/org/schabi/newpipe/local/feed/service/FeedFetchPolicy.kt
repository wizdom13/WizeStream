/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed.service

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.schabi.newpipe.R
import org.schabi.newpipe.database.stream.StreamUploadDate
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.feed.FeedRetentionPolicy

internal enum class FeedFetchMode(val key: String, val days: Long? = null, val limit: Int? = null) {
    EXISTING("existing"),
    TODAY("today", days = 1),
    TODAY_YESTERDAY("today_yesterday", days = 2),
    WEEK("week", days = 7),
    MONTH("month", days = 30),
    LATEST_5("latest_5", limit = 5),
    LATEST_10("latest_10", limit = 10),
    LATEST_25("latest_25", limit = 25)
}

/** Settings are captured before extraction and compared again before cache replacement. */
internal data class FeedFetchOptions(
    val mode: FeedFetchMode = FeedFetchMode.EXISTING,
    val keepOlder: Boolean = true,
    val tabs: Set<String>,
    val extendedHistory: Boolean = false
) {
    val custom: Boolean get() = mode != FeedFetchMode.EXISTING || !keepOlder

    fun policy(now: OffsetDateTime = OffsetDateTime.now(), zone: ZoneId = ZoneId.systemDefault()): FeedFetchPolicy = FeedFetchPolicy(
        mode,
        now,
        zone,
        FeedRetentionPolicy.cutoff(now.withOffsetSameInstant(ZoneOffset.UTC).toLocalDate(), extendedHistory)
    )

    companion object {
        const val MODE_KEY = "feed_fetch_window"
        const val KEEP_OLDER_KEY = "feed_keep_older_items"

        fun read(context: Context, preferences: SharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)): FeedFetchOptions {
            val enabled = preferences.getStringSet(context.getString(R.string.feed_fetch_channel_tabs_key), null)
            val tabs = listOf(
                ChannelTabs.VIDEOS to R.string.fetch_channel_tabs_videos,
                ChannelTabs.TRACKS to R.string.fetch_channel_tabs_tracks,
                ChannelTabs.SHORTS to R.string.fetch_channel_tabs_shorts,
                ChannelTabs.LIVESTREAMS to R.string.fetch_channel_tabs_livestreams,
                ChannelTabs.PODCASTS to R.string.fetch_channel_tabs_podcasts,
                ChannelTabs.COURSES to R.string.fetch_channel_tabs_courses,
                "likes" to R.string.fetch_channel_tabs_likes
            ).filter { (_, key) -> enabled == null || context.getString(key) in enabled }.mapTo(linkedSetOf()) { it.first }
            return FeedFetchOptions(
                mode = FeedFetchMode.entries.firstOrNull { it.key == preferences.getString(MODE_KEY, "existing") } ?: FeedFetchMode.EXISTING,
                keepOlder = preferences.getBoolean(KEEP_OLDER_KEY, true),
                tabs = tabs,
                extendedHistory = preferences.getBoolean(context.getString(R.string.feed_extended_history_key), false)
            )
        }
    }
}

/** Applies only to subscription feed extraction; channel browsing never uses this policy. */
internal class FeedFetchPolicy(
    val mode: FeedFetchMode = FeedFetchMode.EXISTING,
    private val now: OffsetDateTime = OffsetDateTime.now(),
    zone: ZoneId = ZoneId.systemDefault(),
    val retentionCutoff: OffsetDateTime? = null
) {
    val cutoff: OffsetDateTime? = mode.days?.let {
        now.atZoneSameInstant(zone).toLocalDate().minusDays(it - 1).atStartOfDay(zone).toOffsetDateTime()
    }

    fun select(items: List<StreamInfoItem>): List<StreamInfoItem> {
        if (mode == FeedFetchMode.EXISTING) return items
        val unique = preferSchedules(items).distinctBy(::identity).filter { withinRetention(it, retentionCutoff) }
        val lowerBound = cutoff
        if (lowerBound != null) {
            return unique.filter { isLiveOrUpcoming(it) || sourceDate(it)?.isBefore(lowerBound) != true }
        }
        val count = mode.limit ?: return unique
        // Live/scheduled entries remain eligible. Undated uploads use stable source order after
        // dated uploads, never an invented publication date or a title-based classification.
        return unique.withIndex().sortedWith(
            compareBy<IndexedValue<StreamInfoItem>> { priority(it.value) }
                .thenByDescending { sourceDate(it.value) }
                .thenBy { it.index }
        ).take(count).map { it.value }
    }

    /** A whole old page can end the window; one pinned old upload cannot. */
    fun reachedBoundary(page: List<StreamInfoItem>, fetched: List<StreamInfoItem>): Boolean {
        val boundary = cutoff ?: latestBoundary(fetched) ?: return false
        val uploads = page.filterNot(::isLiveOrUpcoming)
        return uploads.isNotEmpty() && uploads.all { sourceDate(it)?.isBefore(boundary) == true }
    }

    private fun latestBoundary(items: List<StreamInfoItem>): OffsetDateTime? {
        val count = mode.limit ?: return null
        val selected = select(items)
        if (selected.size < count || selected.any { isLiveOrUpcoming(it) || sourceDate(it) == null }) return null
        return selected.mapNotNull(::sourceDate).minOrNull()
    }

    fun isLiveOrUpcoming(item: StreamInfoItem): Boolean = item.streamType in setOf(StreamType.LIVE_STREAM, StreamType.AUDIO_LIVE_STREAM) ||
        (item.upcomingStatus ?: (sourceDate(item)?.isAfter(now) == true))

    fun withinRetention(item: StreamInfoItem, oldestAllowedDate: OffsetDateTime?): Boolean = oldestAllowedDate == null || isLiveOrUpcoming(item) || sourceDate(item)?.isBefore(oldestAllowedDate) != true

    private fun priority(item: StreamInfoItem): Int = when {
        isLiveOrUpcoming(item) -> 0
        sourceDate(item) != null -> 1
        else -> 2
    }

    companion object {
        /** Resolve conflicting copies from the Videos and Live tabs before applying limits. */
        fun preferSchedules(items: List<StreamInfoItem>): List<StreamInfoItem> {
            if (items.none { it.upcomingStatus == true }) return items
            val scheduled = items.filter { it.upcomingStatus == true }.mapTo(hashSetOf(), ::identity)
            val result = ArrayList<StreamInfoItem>(items.size)
            val positions = hashMapOf<Pair<Int, String>, Int>()
            for (item in items) {
                val key = identity(item)
                if (key !in scheduled) {
                    result.add(item)
                    continue
                }
                val index = positions[key]
                if (index == null) {
                    positions[key] = result.size
                    result.add(item)
                } else if (scheduleRank(item) >= scheduleRank(result[index])) {
                    result[index] = item
                }
            }
            return result
        }

        private fun scheduleRank(item: StreamInfoItem): Int = when {
            item.streamType == StreamType.POST_LIVE_STREAM || item.streamType == StreamType.POST_LIVE_AUDIO_STREAM -> 4
            item.streamType == StreamType.LIVE_STREAM || item.streamType == StreamType.AUDIO_LIVE_STREAM -> 3
            item.upcomingStatus != true -> 0
            item.uploadDate?.isApproximation == false -> 2
            else -> 1
        }

        fun identity(item: StreamInfoItem): Pair<Int, String> = item.serviceId to item.url

        fun sourceDate(item: StreamInfoItem): OffsetDateTime? = item.uploadDate?.takeUnless {
            StreamUploadDate.isSynthetic(item.serviceId, it.isApproximation, item.textualUploadDate)
        }?.offsetDateTime()
    }
}
