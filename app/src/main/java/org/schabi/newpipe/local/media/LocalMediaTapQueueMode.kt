/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import android.content.Context
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue

/** Applies only to individual library row taps, not explicit group or playlist playback. */
internal enum class LocalMediaTapQueueMode(val key: String) {
    SINGLE("single"),
    FOLLOWING("following"),
    ALL("all");

    fun queue(selected: LocalMediaItem, displayed: List<LocalMediaItem>): LocalMediaPlayQueue {
        val index = displayed.indexOf(selected)
        val (items, start) = when {
            this == SINGLE || index < 0 -> listOf(selected) to 0
            this == FOLLOWING -> displayed.subList(index, displayed.size) to 0
            else -> displayed to index
        }
        return LocalMediaPlayQueue(items.map(LocalMediaItem::toPlayQueueItem), start)
    }

    companion object {
        fun fromKey(key: String?): LocalMediaTapQueueMode = entries.firstOrNull { it.key == key } ?: SINGLE

        fun read(context: Context): LocalMediaTapQueueMode = fromKey(
            PreferenceManager.getDefaultSharedPreferences(context).getString(context.getString(R.string.local_media_tap_queue_key), null)
        )
    }
}
