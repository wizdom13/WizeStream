/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.database.feed.model

/** A compact row: no thumbnails, titles, history aggregates or extractor objects. */
data class GroupWatchCandidate(
    val streamId: Long,
    val durationSeconds: Long
)
