/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription.activity

import java.util.concurrent.TimeUnit
import org.schabi.newpipe.database.feed.dao.SubscriptionActivity
import org.schabi.newpipe.database.subscription.SubscriptionEntity

internal enum class ActivityQuality { CURRENT, FAILED, UNAVAILABLE, STALE, UNKNOWN }

internal class SubscriptionActivityFilter(
    private val now: Long,
    private val modes: Int,
    private val unavailable: Set<Long> = emptySet()
) {
    fun quality(row: SubscriptionActivity): ActivityQuality {
        val channel = row.channel
        val expected = if (channel.serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID) {
            Integer.bitCount(channel.youtubeModeMask and modes)
        } else {
            1
        }
        return when {
            row.failed && channel.uid in unavailable -> ActivityQuality.UNAVAILABLE

            row.failed -> ActivityQuality.FAILED

            row.latest == null || row.undated -> ActivityQuality.UNKNOWN

            channel.feedMuted || row.refreshModes < expected || row.refreshed == null ||
                row.refreshed !in (now - TimeUnit.DAYS.toMillis(7))..now -> ActivityQuality.STALE

            else -> ActivityQuality.CURRENT
        }
    }

    fun results(
        rows: List<SubscriptionActivity>,
        oldestFirst: Boolean,
        days: Int? = null,
        only: ActivityQuality? = null
    ): List<SubscriptionActivity> {
        val cutoff = days?.let { now - TimeUnit.DAYS.toMillis(it.toLong()) }
        return rows.filter { row ->
            (only == null || quality(row) == only) &&
                (cutoff == null || (quality(row) == ActivityQuality.CURRENT && row.latest != null && row.latest <= cutoff))
        }.sortedWith(
            compareBy<SubscriptionActivity> { it.latest == null }
                .thenBy { if (oldestFirst) it.latest else it.latest?.unaryMinus() }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.channel.name.orEmpty() }
                .thenBy { it.channel.uid }
        )
    }
}
