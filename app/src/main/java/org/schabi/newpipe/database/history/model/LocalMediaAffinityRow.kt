/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.database.history.model

import org.schabi.newpipe.extractor.stream.StreamType

/** Text and visit counts only, for a bounded profile-local recommendation snapshot. */
data class LocalMediaAffinityRow(
    val url: String,
    val artist: String,
    val album: String?,
    val streamType: StreamType,
    val latestAccessMillis: Long,
    val watchCount: Long
)
