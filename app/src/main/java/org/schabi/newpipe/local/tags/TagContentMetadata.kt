/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import java.time.LocalDate
import java.time.ZoneOffset
import org.schabi.newpipe.extractor.stream.StreamType

internal enum class TagContentType {
    VIDEO,
    SHORT,
    AUDIO,
    LIVE,
    ENDED_LIVE
}

internal object TagContentMetadata {
    fun type(streamType: StreamType?, shortForm: Boolean): TagContentType? = when (streamType) {
        StreamType.VIDEO_STREAM -> if (shortForm) TagContentType.SHORT else TagContentType.VIDEO
        StreamType.AUDIO_STREAM -> TagContentType.AUDIO
        StreamType.LIVE_STREAM, StreamType.AUDIO_LIVE_STREAM -> TagContentType.LIVE
        StreamType.POST_LIVE_STREAM, StreamType.POST_LIVE_AUDIO_STREAM -> TagContentType.ENDED_LIVE
        else -> null
    }

    fun duration(streamType: StreamType?, seconds: Long): Long? {
        return seconds.takeIf { it > 0 && (streamType == StreamType.VIDEO_STREAM || streamType == StreamType.AUDIO_STREAM) }
    }

    /** Inclusive dates in UTC; an omitted bound remains unknown/unbounded, not today. */
    fun publicationRange(from: String, through: String): Pair<Long?, Long?> {
        fun parse(text: String): LocalDate? {
            if (text.isBlank()) return null
            require(text.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")))
            return LocalDate.parse(text).also { require(it.year in 1..9999) }
        }
        val start = parse(from.trim())
        val end = parse(through.trim())
        require(start == null || end == null || !end.isBefore(start))
        return start?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli() to
            end?.plusDays(1)?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
    }

    /** Optional inclusive minute bounds, converted to exact seconds; reject overflow. */
    fun durationRange(from: String, through: String): Pair<Long?, Long?> {
        fun parse(text: String): Long? {
            if (text.isBlank()) return null
            return requireNotNull(text.trim().toLongOrNull()).also { require(it in 0..1_000_000) } * 60
        }
        val start = parse(from)
        val end = parse(through)
        require(start == null || end == null || start <= end)
        return start to end
    }
}
