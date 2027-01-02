/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import android.content.Context
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.util.ServiceHelper

/** Discover is optional. The default Home destination remains the subscription library. */
object PodcastHome : org.schabi.newpipe.podcasts.PodcastSections {
    @JvmStatic
    fun isSelected(context: Context): Boolean = ServiceHelper.getSelectedServiceId(context) == ServiceList.Podcasts.serviceId

    override val showChart: Int get() = org.schabi.newpipe.R.string.podcast_top_shows

    @JvmStatic
    fun usesSubscriptions(context: Context, tabs: List<Tab>): Boolean = isSelected(context) && tabs.any { it is Tab.DefaultKioskTab }

    override val episodeChart: Int get() = org.schabi.newpipe.R.string.podcast_trending_episodes
}
