/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.info_list.holder

import android.content.Context
import android.view.View
import android.widget.TextView
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.util.Localization

object ChannelItemCounts {
    fun subscriberCount(context: Context, serviceId: Int, count: Long): String? {
        // The podcast extractor does not provide subscriber counts.
        if (serviceId == ServiceList.Podcasts.serviceId) return null
        return if (count >= 0) {
            Localization.shortSubscriberCount(context, count)
        } else {
            context.getString(R.string.subscribers_count_not_available)
        }
    }

    @JvmStatic
    fun bindSubscriberCount(view: TextView, serviceId: Int, count: Long) {
        val label = subscriberCount(view.context, serviceId, count)
        view.text = label
        view.visibility = if (label == null) View.GONE else View.VISIBLE
    }

    @JvmStatic
    fun streamCount(context: Context, item: ChannelInfoItem): String {
        val count = item.streamCount
        if (item.serviceId != ServiceList.Podcasts.serviceId || count < 0) return Localization.localizeStreamCount(context, count)
        return context.resources.getQuantityString(R.plurals.podcast_episodes, count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), Localization.localizeNumber(count))
    }
}
