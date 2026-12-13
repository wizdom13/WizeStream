/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import android.content.Context
import org.schabi.newpipe.R

object StationQueuePosition {
    internal fun position(index: Int, size: Int): Int? = if (index in 0 until size) index + 1 else null

    @JvmStatic
    fun label(context: Context, queue: PlayQueue?): String? {
        if (queue == null) return null
        val item = queue.item ?: return null
        if (!item.isRadio && !item.isLiveTv) return null
        val size = queue.size()
        val position = position(queue.index, size) ?: return null
        return context.getString(R.string.station_queue_position, position, size)
    }
}
