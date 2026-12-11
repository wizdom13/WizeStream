/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.playlist

import org.schabi.newpipe.databinding.FragmentPlaylistBinding
import org.schabi.newpipe.util.ListControlsHeader

/** Compatibility adapter for the existing fragment binding; shared rendering lives in ListControlsHeader. */
internal object PlaylistQuickFilterControls {
    fun interface EnabledListener {
        fun changed(enabled: Boolean)
    }

    private fun header(binding: FragmentPlaylistBinding) = ListControlsHeader(
        binding.historyQuickFiltersPanel,
        binding.historyQuickFiltersEnabled,
        binding.historyQuickFiltersExpand,
        binding.streamFilterChips,
        collapseRowsOnly = true
    )

    @JvmStatic
    fun effectiveSelection(saved: String, enabled: Boolean): String = ListControlsHeader.effectiveSelection(saved, enabled)

    @JvmStatic
    fun bind(binding: FragmentPlaylistBinding, enabled: Boolean, collapsed: Boolean, changed: EnabledListener, toggle: Runnable) {
        header(binding).bind(enabled, collapsed, true, { changed.changed(it) }, toggle)
    }

    @JvmStatic
    fun update(binding: FragmentPlaylistBinding, enabled: Boolean, collapsed: Boolean) {
        header(binding).update(enabled, collapsed, true)
    }
}
