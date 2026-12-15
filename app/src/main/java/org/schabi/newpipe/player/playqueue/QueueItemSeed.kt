/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import org.schabi.newpipe.database.history.model.HistoryQueueRow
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
    fun isLocalMedia(): Boolean = sourceType == StreamEntity.SOURCE_TYPE_LOCAL

    // Direct live items always materialize with unknown duration, even if an old
    // database row contains a stale finite value.
    fun durationSeconds(): Long = when (sourceType) {
        StreamEntity.SOURCE_TYPE_RADIO, StreamEntity.SOURCE_TYPE_LIVE_TV -> -1L
        else -> duration
    }

    /** Check remote deletion candidates without allocating a stream identity for each row. */
    fun remoteUrlForService(requestedServiceId: Int): String? = when (sourceType) {
        StreamEntity.SOURCE_TYPE_LOCAL,
        StreamEntity.SOURCE_TYPE_RADIO,
        StreamEntity.SOURCE_TYPE_LIVE_TV -> null

        else -> url.takeIf { requestedServiceId < 0 || requestedServiceId == serviceId }
    }

    /** Match the effective identity produced by StreamEntity.toPlayQueueItem, not raw database IDs. */
    fun identity(): QueueStreamIdentity = when (sourceType) {
        StreamEntity.SOURCE_TYPE_LOCAL -> QueueStreamIdentity(PlayQueueItem.SourceType.LOCAL, PlayQueueItem.LOCAL_SERVICE_ID, url)
        StreamEntity.SOURCE_TYPE_RADIO -> QueueStreamIdentity(PlayQueueItem.SourceType.RADIO, PlayQueueItem.RADIO_SERVICE_ID, url.substringBefore("#"))
        StreamEntity.SOURCE_TYPE_LIVE_TV -> QueueStreamIdentity(PlayQueueItem.SourceType.LIVE_TV, PlayQueueItem.LIVE_TV_SERVICE_ID, url)
        else -> QueueStreamIdentity(PlayQueueItem.SourceType.REMOTE, serviceId, url)
    }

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
        fun from(row: HistoryQueueRow): QueueItemSeed = QueueItemSeed(
            row.serviceId, row.url, row.title, row.streamType, row.duration,
            row.uploader, row.uploaderUrl, row.thumbnailUrl, row.sourceType,
            row.mimeType, row.localMediaId, row.localAlbum, row.localFolder, row.shortFormContent
        )

        fun from(stream: StreamEntity): QueueItemSeed = QueueItemSeed(
            stream.serviceId, stream.url, stream.title, stream.streamType,
            stream.duration, stream.uploader, stream.uploaderUrl, stream.thumbnailUrl,
            stream.sourceType, stream.mimeType, stream.localMediaId, stream.localAlbum,
            stream.localFolder, stream.isShortFormContent
        )
    }
}

/** The same immutable fields compared by PlayQueueItem.isSameItem. */
internal data class QueueStreamIdentity(
    val source: PlayQueueItem.SourceType,
    val serviceId: Int,
    val url: String
) {
    companion object {
        fun from(item: PlayQueueItem) = QueueStreamIdentity(item.sourceType, item.serviceId, item.url)
    }
}
