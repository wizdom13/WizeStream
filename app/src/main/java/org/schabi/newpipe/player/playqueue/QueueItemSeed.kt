/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import org.schabi.newpipe.database.history.model.HistoryQueueRow
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

/** Playback-only metadata, detached from Room entities, progress, and selection windows. */
internal class QueueItemSeed private constructor(
    private val serviceId: Int,
    private val url: String,
    private val streamType: StreamType,
    private val duration: Long,
    private val sourceType: String,
    private val localMediaId: Long?,
    private val shortForm: Boolean,
    private val inlineDetails: HistoryMetadataWindow.Details?,
    private val page: HistoryMetadataWindow.Page? = null,
    private val offset: Int = 0,
    private val audioOnly: Boolean = false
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

    internal fun details(): HistoryMetadataWindow.Details = inlineDetails ?: checkNotNull(page).read(offset)

    internal fun packed(page: HistoryMetadataWindow.Page, offset: Int) = QueueItemSeed(
        serviceId,
        url,
        streamType,
        duration,
        sourceType,
        localMediaId,
        shortForm,
        null,
        page,
        offset,
        audioOnly
    )

    fun materialize(): PlayQueueItem {
        val metadata = details()
        return StreamEntity(
            serviceId = serviceId,
            url = url,
            title = metadata.title,
            streamType = streamType,
            duration = duration,
            uploader = metadata.uploader,
            uploaderUrl = metadata.uploaderUrl,
            thumbnailUrl = metadata.thumbnailUrl,
            sourceType = sourceType,
            mimeType = metadata.mimeType,
            localMediaId = localMediaId,
            localAlbum = metadata.album,
            localFolder = metadata.folder,
            isShortFormContent = shortForm
        ).toPlayQueueItem().apply { playlistAudioOnly = audioOnly }
    }

    companion object {
        fun from(row: HistoryQueueRow): QueueItemSeed = QueueItemSeed(
            row.serviceId,
            row.url,
            row.streamType,
            row.duration,
            row.sourceType,
            row.localMediaId,
            row.shortFormContent,
            HistoryMetadataWindow.Details(
                row.title,
                row.uploader,
                row.uploaderUrl,
                row.thumbnailUrl,
                row.mimeType,
                row.localAlbum,
                row.localFolder
            )
        )

        fun from(stream: StreamEntity, audioOnly: Boolean = false): QueueItemSeed = QueueItemSeed(
            stream.serviceId,
            stream.url,
            stream.streamType,
            stream.duration,
            stream.sourceType,
            stream.localMediaId,
            stream.isShortFormContent,
            HistoryMetadataWindow.Details(
                stream.title,
                stream.uploader,
                stream.uploaderUrl,
                stream.thumbnailUrl,
                stream.mimeType,
                stream.localAlbum,
                stream.localFolder
            ),
            audioOnly = audioOnly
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
