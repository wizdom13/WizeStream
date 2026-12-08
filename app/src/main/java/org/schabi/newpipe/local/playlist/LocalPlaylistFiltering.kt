/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.playlist

import java.util.Locale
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
        val normalizedQuery = ContextualSearchHelper.normalizeQuery(query).lowercase(Locale.ROOT)
        val hasQuery = normalizedQuery.isNotEmpty()
        if (!selection.isActive && !hasQuery) return LocalPlaylistSorting.sort(entries, sort)
        val filtered = entries.filter { entry ->
            if (selection.isActive && !selection.matches(entry)) {
                false
            } else {
                val stream = entry.streamEntity
                !hasQuery || matchesNormalized(stream.title, normalizedQuery) ||
                    matchesNormalized(stream.uploader, normalizedQuery) ||
                    matchesNormalized(stream.localAlbum, normalizedQuery) ||
                    matchesNormalized(stream.localFolder, normalizedQuery) ||
                    matchesNormalized(noteSearchText[entry.streamId], normalizedQuery)
            }
        }
        // filter() already owns an independent ordered snapshot.
        return if (sort == LocalPlaylistSortMode.PLAYLIST_ORDER) filtered else LocalPlaylistSorting.sort(filtered, sort)
    }

    private fun matchesNormalized(value: String?, query: String): Boolean = value?.lowercase(Locale.ROOT)?.contains(query) == true
}
