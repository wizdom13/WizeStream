/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.ViewCompat
import androidx.core.view.children
import androidx.core.view.isVisible
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentFeedBinding

/** Hiding the chip rows and temporarily bypassing their selections are independent actions. */
internal object FeedQuickFilterControls {
    fun bind(binding: FragmentFeedBinding, state: FeedQuickFilterState, onEnabledChanged: () -> Unit) {
        binding.feedQuickFiltersEnabled.setOnCheckedChangeListener(null)
        update(binding, state)
        binding.feedQuickFiltersEnabled.setOnCheckedChangeListener { _, enabled ->
            state.enabled = enabled
            update(binding, state)
            onEnabledChanged()
        }
        binding.feedQuickFiltersExpand.setOnClickListener {
            state.toggleCollapsed()
            update(binding, state)
        }
    }

    fun update(binding: FragmentFeedBinding, state: FeedQuickFilterState) {
        val refreshing = binding.refreshProgressContainer.isVisible
        binding.feedQuickFiltersPanel.isVisible = !refreshing
        binding.streamFilterChips.root.isVisible = !refreshing && !state.collapsed
        binding.feedQuickFiltersEnabled.isChecked = state.enabled
        ViewCompat.setStateDescription(
            binding.feedQuickFiltersEnabled,
            binding.root.context.getString(if (state.enabled) R.string.feed_quick_filters_on else R.string.feed_quick_filters_off)
        )
        val expandDescription = binding.root.context.getString(
            if (state.collapsed) R.string.feed_quick_filters_expand else R.string.feed_quick_filters_collapse
        )
        binding.feedQuickFiltersExpand.contentDescription = expandDescription
        TooltipCompat.setTooltipText(binding.feedQuickFiltersExpand, expandDescription)
        binding.feedQuickFiltersExpand.rotation = if (state.collapsed) 0f else 180f
        val chips = binding.streamFilterChips
        (chips.streamFilterChipGroup.children + chips.watchFilterChipGroup.children + sequenceOf(chips.filterDownloaded))
            .forEach { it.isEnabled = state.enabled }
    }
}
