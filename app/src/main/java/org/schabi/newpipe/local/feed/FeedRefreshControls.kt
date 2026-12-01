/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import androidx.core.view.isVisible
import org.schabi.newpipe.databinding.FragmentFeedBinding

internal object FeedRefreshControls {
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
