// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.fragments.list.channel

import android.widget.ImageButton
import androidx.core.view.isVisible
import org.schabi.newpipe.R
import org.schabi.newpipe.database.subscription.NotificationMode
import org.schabi.newpipe.database.subscription.SubscriptionEntity

object ChannelNotificationBell {
    @JvmStatic
    fun bind(button: ImageButton, subscription: SubscriptionEntity?) {
        button.isVisible = subscription != null
        if (subscription == null) return
        val (icon, label) = when (subscription.notificationMode) {
            NotificationMode.ENABLED -> R.drawable.ic_channel_bell_ringing to R.string.notification_mode_all_uploads
            NotificationMode.KEYWORDS_ONLY -> R.drawable.ic_channel_bell_filtered to R.string.notification_mode_keywords_only
            else -> R.drawable.ic_channel_bell_off to R.string.notification_mode_disabled
        }
        button.setImageResource(icon)
        button.contentDescription = button.context.getString(R.string.channel_notification_state, button.context.getString(label))
    }
}
