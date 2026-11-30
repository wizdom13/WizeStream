/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import android.content.Context
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.util.ServiceHelper

/** Podcasts have no discovery kiosk; their default Home destination is the subscription library. */
object PodcastHome {
    @JvmStatic
    fun isSelected(context: Context): Boolean = ServiceHelper.getSelectedServiceId(context) == ServiceList.Podcasts.serviceId

    @JvmStatic
    fun usesSubscriptions(context: Context, tabs: List<Tab>): Boolean = isSelected(context) && tabs.any { it is Tab.DefaultKioskTab }
}
