/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed.notifications

import android.content.Context
import java.time.LocalDate
import java.time.ZoneOffset
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.local.feed.FeedRetentionPolicy

/** Imported channels have no network snapshot. Only alert on uploads newer than enablement. */
internal object ImportedNotificationBaseline {
    private fun store(context: Context) = context.getSharedPreferences("imported_notification_cutoffs", Context.MODE_PRIVATE)

    fun save(context: Context, profile: String, ids: List<Long>, now: Long) {
        if (ids.isEmpty()) return
        val prefs = store(context)
        val editor = prefs.edit()
        val oldest = FeedRetentionPolicy.cutoff(LocalDate.now(ZoneOffset.UTC), true).toInstant().toEpochMilli()
        prefs.all.forEach { (key, value) ->
            if (value is Long && value < oldest) editor.remove(key)
        }
        ids.forEach { editor.putLong("$profile:$it", now) }
        editor.apply()
    }

    fun cutoff(context: Context, subscription: SubscriptionEntity): Long = store(context).getLong("${subscription.profileId}:${subscription.uid}", Long.MIN_VALUE)
}
