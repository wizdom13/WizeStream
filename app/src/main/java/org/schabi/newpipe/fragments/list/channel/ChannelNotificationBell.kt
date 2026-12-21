// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.fragments.list.channel

import android.view.View
import androidx.core.view.isVisible
import org.schabi.newpipe.R
import org.schabi.newpipe.database.subscription.NotificationMode
import org.schabi.newpipe.database.subscription.SubscriptionEntity

object ChannelNotificationBell {
    @JvmStatic
    fun bind(button: View, subscription: SubscriptionEntity?) {
        button.isVisible = subscription != null
        if (subscription == null) return
        val label = when (subscription.notificationMode) {
            NotificationMode.ENABLED -> R.string.notification_mode_all_uploads
            NotificationMode.KEYWORDS_ONLY -> R.string.notification_mode_keywords_only
            else -> R.string.notification_mode_disabled
        }
        button.alpha = if (subscription.notificationMode == NotificationMode.DISABLED) 0.6f else 1f
        button.contentDescription = button.context.getString(R.string.channel_notification_state, button.context.getString(label))
    }
}
