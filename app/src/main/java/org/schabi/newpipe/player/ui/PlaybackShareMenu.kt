/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.view.Menu
import android.view.View
import android.widget.Toast
import androidx.appcompat.widget.PopupMenu
import java.util.function.Supplier
import org.schabi.newpipe.R
import org.schabi.newpipe.util.external_communication.ShareUtils

/** The supplier is evaluated at selection, so a retired queue item cannot acquire a new position. */
object PlaybackShareMenu {
    @JvmStatic
    fun direct(context: android.content.Context) = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getBoolean("direct_video_share", false)

    @JvmStatic
    fun create(anchor: View, share: Runnable, timestampedUrl: Supplier<String?>): PopupMenu = PopupMenu(anchor.context, anchor).apply {
        menu.add(Menu.NONE, 1, Menu.NONE, R.string.share).setOnMenuItemClickListener {
            share.run()
            true
        }
        menu.add(Menu.NONE, 2, Menu.NONE, R.string.copy_video_url_at_current_time).setOnMenuItemClickListener {
            val url = timestampedUrl.get()
            if (url == null) {
                Toast.makeText(anchor.context, R.string.playback_time_unavailable, Toast.LENGTH_SHORT).show()
            } else {
                ShareUtils.copyToClipboard(anchor.context, url)
            }
            true
        }
    }
}
