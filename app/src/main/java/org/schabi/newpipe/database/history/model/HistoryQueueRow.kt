/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.database.history.model

import org.schabi.newpipe.extractor.stream.StreamType

/** Playback-only projection; the selected history IDs already define membership and order. */
data class HistoryQueueRow(
    val streamId: Long,
    val serviceId: Int,
    val url: String,
    val title: String,
    val streamType: StreamType,
    val duration: Long,
    val uploader: String,
    val uploaderUrl: String?,
    val thumbnailUrl: String?,
    val sourceType: String,
    val mimeType: String?,
    val localMediaId: Long?,
    val localAlbum: String?,
    val localFolder: String?,
    val shortFormContent: Boolean
)
