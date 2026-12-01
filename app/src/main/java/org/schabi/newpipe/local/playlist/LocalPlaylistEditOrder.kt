/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.playlist

import android.content.Context
import android.widget.Toast
import org.schabi.newpipe.R
import org.schabi.newpipe.database.LocalItem
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.local.ListSeparators

/** Keeps the saved order in sync with an editable view without sorting away a user's move. */
object LocalPlaylistEditOrder {
    class Move internal constructor(
        private val before: List<PlaylistStreamEntry>,
        private val expected: List<PlaylistStreamEntry>,
        private val from: Int,
        private val boundary: Int,
        private val separators: ListSeparators
    ) {
        internal fun apply(after: List<PlaylistStreamEntry>) {
            // A stream ID is not an occurrence: a playlist may contain the same video twice.
            if (after.size != expected.size || after.indices.any { after[it] !== expected[it] }) return
            separators.moveSelected(before, setOf(from), boundary)
        }
    }

    /** Snapshot before the adapter mutates; visible headings are already moved by the adapter. */
    @JvmStatic
    fun beforeMove(
        saved: List<PlaylistStreamEntry>,
        displayed: List<LocalItem>,
        fromIndex: Int,
        toIndex: Int,
        sortName: String,
        filtered: Boolean,
        separatorLayoutEnabled: Boolean,
        separators: ListSeparators?
    ): Move? {
        if (filtered || separatorLayoutEnabled || separators == null) return null
        val entries = displayed.filterIsInstance<PlaylistStreamEntry>()
        if (fromIndex !in entries.indices || toIndex !in entries.indices || fromIndex == toIndex) return null

        val reverse = LocalPlaylistSortMode.fromName(sortName) == LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER
        // Metadata sorts adopt their current display as custom order. Independent heading positions
        // stay in that starting view; only the accepted occurrence move shifts those positions.
        val before = if (reverse) entries.asReversed().toList() else entries
        val from = if (reverse) entries.lastIndex - fromIndex else fromIndex
        val to = if (reverse) entries.lastIndex - toIndex else toIndex
        // Migrate any legacy item-anchored headings against the original saved order first.
        separators.labels(saved)
        val labels = separators.labels(before)
        val itemRows = (0 until before.size + labels.size).filterNot(labels::containsKey)
        val boundary = itemRows[to] + if (from < to) 1 else 0
        val expected = before.toMutableList().apply { add(to, removeAt(from)) }
        return Move(before, expected, from, boundary, separators)
    }

    @JvmStatic
    fun capture(saved: MutableList<PlaylistStreamEntry>, displayed: List<LocalItem>, sortName: String, filtered: Boolean) {
        if (filtered) return
        val entries = displayed.filterIsInstance<PlaylistStreamEntry>()
        val canonical = when (LocalPlaylistSortMode.fromName(sortName)) {
            LocalPlaylistSortMode.PLAYLIST_ORDER -> entries
            LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER -> entries.asReversed()
            else -> return
        }
        saved.clear()
        saved.addAll(canonical)
    }

    /** Called only after an accepted drag; entering edit mode alone never changes the sort. */
    @JvmStatic
    fun afterMove(
        context: Context,
        profileId: String,
        playlistId: Long,
        saved: MutableList<PlaylistStreamEntry>,
        displayed: List<LocalItem>,
        sortName: String,
        move: Move? = null
    ): String {
        val previous = LocalPlaylistSortMode.fromName(sortName)
        val sort = when (previous) {
            LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER -> previous
            else -> LocalPlaylistSortMode.PLAYLIST_ORDER
        }
        capture(saved, displayed, sort.name, false)
        move?.apply(saved)
        if (sort != previous) {
            LocalPlaylistSortPreferences.set(context, profileId, playlistId, sort)
            Toast.makeText(context, R.string.local_playlist_custom_order_applied, Toast.LENGTH_SHORT).show()
        }
        return sort.name
    }
}
