/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

/** Playback-only metadata, detached from Room entities, progress, and selection windows. */
internal class QueueItemSeed private constructor(
    private val serviceId: Int,
    private val url: String,
    private val title: String,
    private val streamType: StreamType,
    private val duration: Long,
    private val uploader: String,
    private val uploaderUrl: String?,
    private val thumbnailUrl: String?,
    private val sourceType: String,
    private val mimeType: String?,
    private val localMediaId: Long?,
    private val album: String?,
    private val folder: String?,
    private val shortForm: Boolean
) : java.io.Serializable {
    fun materialize(): PlayQueueItem = StreamEntity(
        serviceId = serviceId,
        url = url,
        title = title,
        streamType = streamType,
        duration = duration,
        uploader = uploader,
        uploaderUrl = uploaderUrl,
        thumbnailUrl = thumbnailUrl,
        sourceType = sourceType,
        mimeType = mimeType,
        localMediaId = localMediaId,
        localAlbum = album,
        localFolder = folder,
        isShortFormContent = shortForm
    ).toPlayQueueItem()

    companion object {
        fun from(stream: StreamEntity): QueueItemSeed = QueueItemSeed(
            stream.serviceId, stream.url, stream.title, stream.streamType,
            stream.duration, stream.uploader, stream.uploaderUrl, stream.thumbnailUrl,
            stream.sourceType, stream.mimeType, stream.localMediaId, stream.localAlbum,
            stream.localFolder, stream.isShortFormContent
        )
    }
}
