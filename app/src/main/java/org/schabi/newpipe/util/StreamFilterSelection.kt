package org.schabi.newpipe.util

import java.time.OffsetDateTime
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.stream.StreamStatisticsEntry
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.download.DownloadedAvailabilityIndex
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/** OR within each row; AND between content type and watch status. */
class StreamFilterSelection private constructor(val filters: Set<StreamListFilter>) {
    val contentFilters = filters.filterTo(linkedSetOf()) { it in CONTENT_FILTERS }
    val downloadedOnly = StreamListFilter.DOWNLOADED in filters
    val watchFilters = filters - contentFilters - StreamListFilter.DOWNLOADED
    val isActive: Boolean get() = filters.isNotEmpty()
    fun matchesDownloaded(available: Boolean): Boolean = !downloadedOnly || available
    val needsStreamStates: Boolean get() = watchFilters.isNotEmpty()

    fun matches(stream: StreamInfoItem, state: StreamStateEntity?): Boolean {
        return matches(stream, state, includeAudio = StreamListFilter.AUDIO in contentFilters)
    }

    private fun matches(
        stream: StreamInfoItem,
        state: StreamStateEntity?,
        includeAudio: Boolean,
        contentCategory: String? = null
    ): Boolean = matchesMetadata(
        stream.serviceId,
        stream.url,
        stream.streamType,
        stream.duration,
        stream.uploadDate?.offsetDateTime(),
        stream.isShortFormContent,
        stream.upcomingStatus,
        contentCategory ?: HistoryContentCategory.fromStream(stream.serviceId, stream.streamType, null, !stream.albumUrl.isNullOrBlank()),
        state,
        includeAudio
    )

    /** Classify compact database projections without building extractor or image objects. */
    private fun matchesMetadata(
        serviceId: Int,
        url: String,
        streamType: StreamType,
        duration: Long,
        uploadDate: OffsetDateTime?,
        shortFormContent: Boolean,
        upcomingStatus: Boolean?,
        contentCategory: String?,
        state: StreamStateEntity?,
        includeAudio: Boolean
    ): Boolean {
        val category = if (contentFilters.isEmpty()) {
            StreamListFilter.NONE
        } else {
            StreamListFilter.categoryOfMetadata(
                streamType,
                url,
                uploadDate,
                shortFormContent,
                upcomingStatus,
                includeAudio
            )
        }
        val matchesContent = contentFilters.isEmpty() || contentFilters.any { filter ->
            when (filter) {
                StreamListFilter.TRACKS,
                StreamListFilter.PODCASTS,
                StreamListFilter.COURSES -> filter.name == contentCategory

                StreamListFilter.LIVE_AUDIO -> streamType == StreamType.AUDIO_LIVE_STREAM

                StreamListFilter.POST_LIVE_VIDEO -> streamType == StreamType.POST_LIVE_STREAM

                StreamListFilter.POST_LIVE_AUDIO -> streamType == StreamType.POST_LIVE_AUDIO_STREAM

                else -> category == filter
            }
        }
        if (!matchesContent) return false
        val matchesWatch = watchFilters.isEmpty() || watchFilters.any { filter ->
            when (filter) {
                StreamListFilter.UNWATCHED -> state == null || !state.isValid(duration)
                StreamListFilter.WATCHED -> state?.isFinished(duration) == true
                StreamListFilter.PARTIALLY_WATCHED -> state?.isValid(duration) == true && !state.isFinished(duration)
                else -> false
            }
        }
        return matchesWatch &&
            (!downloadedOnly || matchesDownloaded(DownloadedAvailabilityIndex.isAvailable(serviceId, url)))
    }

    fun matchesVisible(
        stream: StreamInfoItem,
        state: StreamStateEntity?,
        visibleCategories: Set<StreamListFilter>,
        showWatched: Boolean,
        showPartiallyWatched: Boolean,
        contentCategory: String? = null
    ): Boolean {
        if (contentFilters.isEmpty() && StreamListFilter.categoryOf(stream) !in visibleCategories) return false
        if (watchFilters.isEmpty()) {
            val finished = state?.isFinished(stream.duration) == true
            val partial = state?.isValid(stream.duration) == true && !finished
            if (finished && !showWatched || partial && !showPartiallyWatched) return false
        }
        return matches(stream, state, includeAudio = true, contentCategory = contentCategory)
    }

    fun matchesLoaded(stream: StreamInfoItem, providerCategory: String?): Boolean {
        val category = HistoryContentCategory.fromStream(stream.serviceId, stream.streamType, providerCategory, !stream.albumUrl.isNullOrBlank())
        return matches(stream, null, includeAudio = true, contentCategory = category)
    }

    fun matches(entry: StreamStatisticsEntry): Boolean {
        if (!isActive) return true
        val stream = entry.streamEntity
        return matchesHistoryMetadata(
            stream.serviceId,
            stream.url,
            stream.title,
            stream.streamType,
            stream.duration,
            stream.uploadDate,
            stream.isShortFormContent,
            stream.upcomingStatus,
            stream.contentCategory,
            entry.streamId,
            entry.progressMillis
        )
    }

    /** History filtering only needs these fields, not image lists or display metadata. */
    @Suppress("UNUSED_PARAMETER")
    internal fun matchesHistoryMetadata(
        serviceId: Int,
        url: String,
        title: String,
        streamType: org.schabi.newpipe.extractor.stream.StreamType,
        duration: Long,
        uploadDate: java.time.OffsetDateTime?,
        shortFormContent: Boolean,
        upcomingStatus: Boolean?,
        contentCategory: String?,
        streamId: Long,
        progressMillis: Long
    ): Boolean {
        if (!isActive) return true
        return matchesMetadata(
            serviceId,
            url,
            streamType,
            duration,
            uploadDate,
            shortFormContent,
            upcomingStatus,
            contentCategory,
            if (needsStreamStates && progressMillis > 0) StreamStateEntity(streamId, progressMillis) else null,
            includeAudio = true
        )
    }

    fun matches(entry: PlaylistStreamEntry): Boolean {
        if (!isActive) return true
        val stream = entry.streamEntity
        // Playlist queries use zero when there is no saved state, including unknown durations.
        val state = if (needsStreamStates && entry.progressMillis > 0) {
            StreamStateEntity(entry.streamId, entry.progressMillis)
        } else {
            null
        }
        return matchesMetadata(
            stream.serviceId,
            stream.url,
            stream.streamType,
            stream.duration,
            stream.uploadDate,
            stream.isShortFormContent,
            stream.upcomingStatus,
            stream.contentCategory,
            state,
            includeAudio = true
        )
    }

    fun forWatchHistory(enabled: Boolean): StreamFilterSelection = if (enabled || watchFilters.isEmpty()) {
        this
    } else {
        StreamFilterSelection(filters - watchFilters)
    }

    fun encode(): String = StreamListFilter.entries.filter { it in filters }.joinToString(",") { it.name }

    companion object {
        val CONTENT_FILTERS = setOf(
            StreamListFilter.TRACKS,
            StreamListFilter.PODCASTS,
            StreamListFilter.COURSES,
            StreamListFilter.LIVE,
            StreamListFilter.VIDEOS,
            StreamListFilter.AUDIO,
            StreamListFilter.LIVE_AUDIO,
            StreamListFilter.POST_LIVE_VIDEO,
            StreamListFilter.POST_LIVE_AUDIO,
            StreamListFilter.SHORTS,
            StreamListFilter.UPCOMING
        )

        @JvmStatic
        fun parse(value: String?): StreamFilterSelection = StreamFilterSelection(
            value.orEmpty().split(",").mapNotNull { name ->
                StreamListFilter.entries.firstOrNull { it.name == name && it != StreamListFilter.NONE }
            }.toSet()
        )
    }
}
