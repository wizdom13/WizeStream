/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.content.Context
import android.view.Menu
import android.view.MenuItem
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList

/** Builds browsing choices without changing the service registry or current playback. */
object ServiceDrawerMenu {
    /** Returns the PeerTube row so the activity can attach its existing instance picker. */
    @JvmStatic
    fun populate(context: Context, menu: Menu, youtubeMusicItemId: Int): MenuItem? {
        menu.removeGroup(R.id.menu_services_group)
        var peertubeItem: MenuItem? = null
        for (entry in ServiceVisibility.getEntries(context)) {
            if (!entry.isVisible || !entry.isAvailable) continue
            val itemId = if (entry.isYoutubeMusic) youtubeMusicItemId else entry.serviceId
            val item = menu.add(R.id.menu_services_group, itemId, Menu.NONE, entry.name)
            if (entry.isYoutubeMusic) {
                item.setIcon(R.drawable.ic_music_note)
            } else {
                item.icon = ServiceHelper.getIconDrawable(context, entry.serviceId)
                if (entry.serviceId == ServiceList.PeerTube.serviceId) peertubeItem = item
            }
        }
        menu.setGroupCheckable(R.id.menu_services_group, true, true)
        menu.findItem(selectedItemId(context, youtubeMusicItemId))?.isChecked = true
        return peertubeItem
    }

    @JvmStatic
    fun selectedItemId(context: Context, youtubeMusicItemId: Int): Int = if (ServiceHelper.isYoutubeMusicMode(context)) {
        youtubeMusicItemId
    } else {
        ServiceHelper.getSelectedServiceId(context)
    }
}
