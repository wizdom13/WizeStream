/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.playlist

import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.ViewCompat
import androidx.core.view.children
import androidx.core.view.isVisible
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentPlaylistBinding

/** Collapse only the chip rows, not the local playlist edit and selection actions. */
internal object PlaylistQuickFilterControls {
    fun interface EnabledListener {
        fun changed(enabled: Boolean)
    }

    @JvmStatic
    fun effectiveSelection(saved: String, enabled: Boolean): String = if (enabled) saved else ""

    @JvmStatic
    fun bind(binding: FragmentPlaylistBinding, enabled: Boolean, collapsed: Boolean, changed: EnabledListener, toggle: Runnable) {
        binding.historyQuickFiltersEnabled.setOnCheckedChangeListener(null)
        update(binding, enabled, collapsed)
        binding.historyQuickFiltersEnabled.setOnCheckedChangeListener { _, value -> changed.changed(value) }
        binding.historyQuickFiltersExpand.setOnClickListener { toggle.run() }
    }

    @JvmStatic
    fun update(binding: FragmentPlaylistBinding, enabled: Boolean, collapsed: Boolean) {
        val context = binding.root.context
        binding.historyQuickFiltersPanel.isVisible = true
        binding.historyQuickFiltersEnabled.isChecked = enabled
        ViewCompat.setStateDescription(
            binding.historyQuickFiltersEnabled,
            context.getString(if (enabled) R.string.feed_quick_filters_on else R.string.feed_quick_filters_off)
        )
        val description = context.getString(if (collapsed) R.string.feed_quick_filters_expand else R.string.feed_quick_filters_collapse)
        binding.historyQuickFiltersExpand.contentDescription = description
        TooltipCompat.setTooltipText(binding.historyQuickFiltersExpand, description)
        binding.historyQuickFiltersExpand.rotation = if (collapsed) 0f else 180f
        val chips = binding.streamFilterChips
        chips.streamFilterScroll.isVisible = !collapsed
        chips.watchFilterScroll.isVisible = !collapsed
        (chips.streamFilterChipGroup.children + chips.watchFilterChipGroup.children + sequenceOf(chips.filterDownloaded))
            .forEach { it.isEnabled = enabled }
    }
}
