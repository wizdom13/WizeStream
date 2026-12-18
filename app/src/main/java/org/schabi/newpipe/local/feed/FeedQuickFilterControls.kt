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
        binding.listControls.root.isVisible = !binding.refreshProgressContainer.isVisible
        header(binding).bind(state.enabled, state.collapsed, !binding.refreshProgressContainer.isVisible, { enabled ->
            state.enabled = enabled
            update(binding, state)
            onEnabledChanged()
        }, {
            state.toggleCollapsed()
            update(binding, state)
        })
    }

    fun update(binding: FragmentFeedBinding, state: FeedQuickFilterState) {
        binding.listControls.root.isVisible = !binding.refreshProgressContainer.isVisible
        header(binding).update(state.enabled, state.collapsed, !binding.refreshProgressContainer.isVisible)
    }
}
