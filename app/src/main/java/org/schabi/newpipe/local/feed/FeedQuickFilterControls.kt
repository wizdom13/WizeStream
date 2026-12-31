/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import androidx.core.view.isVisible
import org.schabi.newpipe.databinding.FragmentFeedBinding
import org.schabi.newpipe.util.ListControlsHeader

/** Feed-specific refresh visibility and session-state adapter. */
internal object FeedQuickFilterControls {
    private fun header(binding: FragmentFeedBinding) = ListControlsHeader.of(binding.listControls)

    fun bind(binding: FragmentFeedBinding, state: FeedQuickFilterState, onEnabledChanged: () -> Unit) {
        ListControlsHeader.placeFeedSortBesideFilters(binding.listControls)
        val sort = binding.listControls.sortButtonText
        if (sort.resources.configuration.screenWidthDp >= 600) sort.maxLines = 2
        binding.listControls.root.isVisible = true
        header(binding).bind(state.enabled, state.collapsed, true, { enabled ->
            state.enabled = enabled
            update(binding, state)
            onEnabledChanged()
        }, {
            state.toggleCollapsed()
            update(binding, state)
        })
    }

    fun update(binding: FragmentFeedBinding, state: FeedQuickFilterState) {
        binding.listControls.root.isVisible = true
        header(binding).update(state.enabled, state.collapsed, true)
    }
}
