/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.playlist

import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.local.search.ContextualSearchHelper
import org.schabi.newpipe.util.StreamFilterSelection

/** Filters the displayed rows without changing the saved order or duplicate occurrences. */
object LocalPlaylistFiltering {
    @JvmStatic
    fun isActive(query: String, filters: String): Boolean = ContextualSearchHelper.isActive(query) || StreamFilterSelection.parse(filters).isActive

    @JvmStatic
    fun itemsForDisplay(
        entries: List<PlaylistStreamEntry>,
        filters: String,
        query: String,
        noteSearchText: Map<Long, String>,
        sort: LocalPlaylistSortMode
    ): List<PlaylistStreamEntry> {
        val selection = StreamFilterSelection.parse(filters)
        val hasQuery = ContextualSearchHelper.isActive(query)
        if (!selection.isActive && !hasQuery) return LocalPlaylistSorting.sort(entries, sort)
        val filtered = entries.filter { entry ->
            if (selection.isActive && !selection.matches(entry)) {
                false
            } else {
                !hasQuery || ContextualSearchHelper.matches(
                    query,
                    entry.streamEntity.title,
                    entry.streamEntity.uploader,
                    entry.streamEntity.localAlbum,
                    entry.streamEntity.localFolder,
                    noteSearchText[entry.streamId]
                )
            }
        }
        return LocalPlaylistSorting.sort(filtered, sort)
    }
}
