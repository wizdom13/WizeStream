/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import org.schabi.newpipe.database.LocalItem
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.playlist.model.PlaylistStreamEntity
import org.schabi.newpipe.database.stream.StreamStatisticsEntry
import org.schabi.newpipe.database.stream.dao.StreamStateDAO
import org.schabi.newpipe.database.stream.model.StreamStateEntity

/** Reads bounded, profile-scoped windows without changing the caller's row ordering. */
internal object LocalPlaybackStateBatch {
    private const val WINDOW_SIZE = 400

    @JvmStatic
    fun read(
        dao: StreamStateDAO,
        profileId: String,
        items: List<LocalItem>
    ): List<StreamStateEntity?> {
        val result = ArrayList<StreamStateEntity?>(items.size)
        // Leave room for the profile parameter on devices with SQLite's 999-variable limit.
        for (window in items.asSequence().chunked(WINDOW_SIZE)) {
            val ids = window.map { item ->
                when (item) {
                    is StreamStatisticsEntry -> item.streamId
                    is PlaylistStreamEntity -> item.streamUid
                    is PlaylistStreamEntry -> item.streamId
                    else -> null
                }
            }
            val requested = ids.filterNotNull().distinct()
            val states = if (requested.isEmpty()) {
                emptyMap()
            } else {
                dao.getStatesDirectForProfile(profileId, requested).associateBy { it.streamUid }
            }
            // Duplicate occurrences and missing/unsupported rows keep their original positions.
            for (id in ids) {
                result.add(id?.let { states[it] })
            }
        }
        return result
    }
}
