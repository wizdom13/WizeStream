package org.schabi.newpipe.local.feed.service

import java.time.OffsetDateTime
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

internal object FeedItemDateResolver {
    /**
     * Retains undated uploads without claiming to know when they were published.
     *
     * The database needs a timestamp to expire old entries. This approximate first-seen value
     * is kept stable by StreamDAO and is not used as a publication date in the feed. Dates of
     * regular videos from another channel tab cannot establish a Short's publication date.
     * Unparsed date text is cleared so StreamUploadDate recognizes this as first-seen.
     * This also matches undated Shorts already cached by earlier app versions.
     */
    fun forFeed(streams: List<StreamInfoItem>, fetchedAt: OffsetDateTime): List<StreamInfoItem> {
        var index = 0L
        return streams.map { item ->
            if (item.serviceId == ServiceList.YouTube.serviceId && item.uploadDate == null &&
                item.upcomingStatus != true &&
                (item.streamType == StreamType.VIDEO_STREAM || item.streamType == StreamType.AUDIO_STREAM)
            ) {
                // The extractor cache owns the original, including any unparsed schedule text.
                item.feedCopy().apply { uploadDate = DateWrapper(fetchedAt.minusSeconds(index++), true) }
            } else {
                item
            }
        }
    }

    private fun StreamInfoItem.feedCopy() = StreamInfoItem(serviceId, url, name, streamType).also { copy ->
        copy.thumbnailUrl = thumbnailUrl
        copy.albumUrl = albumUrl
        copy.uploaderName = uploaderName
        copy.uploaderId = uploaderId
        copy.uploaderUrl = uploaderUrl
        copy.uploaderAvatarUrl = uploaderAvatarUrl
        copy.setUploaderVerified(isUploaderVerified)
        copy.shortDescription = shortDescription
        copy.duration = duration
        copy.viewCount = viewCount
        copy.startAt = startAt
        copy.setRoundPlayStream(isRoundPlayStream)
        copy.setShortFormContent(isShortFormContent)
        copy.setRequiresMembership(requiresMembership())
        copy.upcomingStatus = upcomingStatus
        copy.contentDisclosure = contentDisclosure
    }
}
