/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.local.feed.FeedAllExclusions

/** Selection follows channel identity, including when search or live database snapshots change. */
internal class FeedExclusionSelection(private val profileId: String, restoredSelection: Set<String> = emptySet()) {
    var channels: List<SubscriptionEntity> = emptyList()
        private set
    private val selected = restoredSelection.toMutableSet()
    var query = ""
    val selectedKeys: Set<String> get() = selected.toSet()
    val visible: List<SubscriptionEntity> get() = channels.filter {
        SubscriptionSearch.matches(query, it) || it.url.orEmpty().contains(query.trim(), ignoreCase = true)
    }

    fun update(subscriptions: List<SubscriptionEntity>, exclusions: Set<String>) {
        channels = subscriptions.filter { it.profileId == profileId && !it.url.isNullOrBlank() && key(it) in exclusions }
            .distinctBy(::key).sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name ?: it.url.orEmpty() })
        selected.retainAll(channels.map(::key).toSet())
    }

    fun updateMuted(subscriptions: List<SubscriptionEntity>) {
        update(subscriptions, subscriptions.filter { it.profileId == profileId && it.feedMuted }.map(::key).toSet())
    }

    fun isSelected(channel: SubscriptionEntity): Boolean = key(channel) in selected

    fun toggle(channel: SubscriptionEntity) {
        val channelKey = key(channel)
        if (channels.none { key(it) == channelKey }) return
        if (!selected.remove(channelKey)) selected.add(channelKey)
    }

    fun allVisibleSelected(): Boolean = visible.isNotEmpty() && visible.all(::isSelected)

    fun toggleVisible() {
        val keys = visible.map(::key).toSet()
        if (allVisibleSelected()) selected.removeAll(keys) else selected.addAll(keys)
    }

    companion object {
        fun key(channel: SubscriptionEntity): String = FeedAllExclusions.channelKey(channel.serviceId, channel.url.orEmpty())
    }
}
