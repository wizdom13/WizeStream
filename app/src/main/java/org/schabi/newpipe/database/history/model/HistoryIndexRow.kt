/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.database.history.model

import java.time.OffsetDateTime
import org.schabi.newpipe.extractor.stream.StreamType

/** Transient database projection used to build a History selection without display metadata. */
data class HistoryIndexRow(
    val streamId: Long,
    val latestAccessDate: OffsetDateTime,
    val watchCount: Long,
    val progressMillis: Long,
    val title: String,
    val uploader: String,
    val serviceId: Int,
    val url: String,
    val streamType: StreamType,
    val duration: Long,
    val uploadDate: OffsetDateTime?,
    val shortFormContent: Boolean,
    val upcomingStatus: Boolean?,
    val contentCategory: String?
)

/** Chronological index projection; avoids title, URL, progress and OffsetDateTime allocations. */
data class HistoryChronologicalRow(
    val streamId: Long,
    val latestAccessMillis: Long
)
