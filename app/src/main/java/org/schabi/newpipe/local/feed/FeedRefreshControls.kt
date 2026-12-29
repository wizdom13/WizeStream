/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import androidx.core.view.isVisible
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.databinding.FragmentFeedBinding

internal object FeedRefreshControls {
    // A deliberate group gesture has the same scope as its Refresh all now action.
    fun forceGroupSwipe(groupId: Long): Boolean = groupId != FeedGroupEntity.GROUP_ALL_ID

    fun update(binding: FragmentFeedBinding, floating: Boolean, pullToRefresh: Boolean) {
        val refreshing = binding.refreshProgressContainer.isVisible
        binding.feedFloatingRefresh.isVisible = floating
        binding.swipeRefreshLayout.isEnabled = pullToRefresh && !floating
        if (!binding.swipeRefreshLayout.isEnabled) binding.swipeRefreshLayout.isRefreshing = false
        binding.refreshIcon.isVisible = !floating
        binding.refreshRootView.isClickable = !floating && !refreshing
        binding.refreshRootView.isFocusable = !floating
        binding.cancelRefreshButton.isVisible = refreshing && !floating
    }
}
