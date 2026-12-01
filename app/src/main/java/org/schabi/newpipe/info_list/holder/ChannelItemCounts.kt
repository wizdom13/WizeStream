/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.info_list.holder

import android.content.Context
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.util.Localization

object ChannelItemCounts {
    @JvmStatic
    fun streamCount(context: Context, item: ChannelInfoItem): String {
        val count = item.streamCount
        if (item.serviceId != ServiceList.Podcasts.serviceId || count < 0) return Localization.localizeStreamCount(context, count)
        return context.resources.getQuantityString(R.plurals.podcast_episodes, count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), Localization.localizeNumber(count))
    }
}
