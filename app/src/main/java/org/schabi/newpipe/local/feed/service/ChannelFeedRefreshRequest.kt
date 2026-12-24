package org.schabi.newpipe.local.feed.service

import org.schabi.newpipe.database.subscription.SubscriptionEntity

/** The saved subscription the user explicitly chose, independent of the current feed scope. */
data class ChannelFeedRefreshRequest @JvmOverloads constructor(
    val profileId: String,
    val subscriptionId: Long,
    val serviceId: Int,
    val url: String,
    val youtubeModeMask: Int,
    val retryMask: Int? = null
) {
    internal val updateMode: Int get() = retryMask ?: youtubeModeMask

    internal fun matches(subscription: SubscriptionEntity): Boolean = subscription.profileId == profileId && subscription.uid == subscriptionId &&
        subscription.serviceId == serviceId && subscription.url == url &&
        subscription.youtubeModeMask == youtubeModeMask &&
        (retryMask == null || (!subscription.feedMuted && retryMask != 0 && retryMask and youtubeModeMask == retryMask))

    companion object {
        @JvmStatic
        fun from(subscription: SubscriptionEntity) = ChannelFeedRefreshRequest(
            subscription.profileId,
            subscription.uid,
            subscription.serviceId,
            requireNotNull(subscription.url),
            subscription.youtubeModeMask
        )
    }
}
