/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import android.content.Context

/** Store only service-scoped digests. Undo removes only the current batch. */
internal object HiddenFeedVideos {
    private fun prefs(context: Context) = context.getSharedPreferences("hidden_feed_videos", Context.MODE_PRIVATE)

    fun read(context: Context, profile: String): Set<String> = prefs(context).getStringSet(profile, emptySet()).orEmpty()

    @Synchronized
    fun hide(context: Context, profile: String, keys: Set<String>): Set<String> {
        val old = read(context, profile)
        val added = keys - old - ""
        prefs(context).edit().putStringSet(profile, old + added).apply()
        return added
    }

    @Synchronized
    fun restore(context: Context, profile: String, keys: Set<String>) {
        prefs(context).edit().putStringSet(profile, read(context, profile) - keys).apply()
    }
}
