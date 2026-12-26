/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.search

import android.view.View
import org.schabi.newpipe.databinding.FragmentSearchBinding
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.util.InfoCache
import org.schabi.newpipe.util.StreamFilterControls
import org.schabi.newpipe.util.StreamFilterSelection
import org.schabi.newpipe.util.StreamListFilter

/** Filter the rendered projection only. Keep provider pagination and saved results intact. */
internal object LoadedSearchFilters {
    @JvmStatic
    fun bind(binding: FragmentSearchBinding, saved: String, listener: StreamFilterControls.Listener) {
        val controls = binding.searchLoadedFilters
        binding.searchLoadedLabel.visibility = binding.searchDownloadedOnly.visibility
        controls.root.visibility = binding.searchDownloadedOnly.visibility
        controls.streamFilterDownloadedControls.visibility = View.GONE
        StreamFilterControls.bind(controls, saved, true, true, true, true, listener)
    }

    @JvmStatic
    fun filter(items: List<InfoItem>, saved: String): List<InfoItem> {
        if (saved.isEmpty()) return items
        val selection = StreamFilterSelection.parse(saved)
        if (selection.contentFilters.isEmpty()) return items
        val useCategory = selection.contentFilters.any {
            it == StreamListFilter.TRACKS || it == StreamListFilter.COURSES || it == StreamListFilter.PODCASTS
        }
        return items.filter { item ->
            if (item !is StreamInfoItem) return@filter false
            val cached = if (useCategory) {
                InfoCache.getInstance().getFromKey(item.serviceId, item.url, InfoCache.Type.STREAM) as? StreamInfo
            } else {
                null
            }
            selection.matchesLoaded(item, cached?.category)
        }
    }
}
