/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.image

import java.net.URI
import kotlin.math.min
import org.schabi.newpipe.extractor.stream.Frameset
import org.schabi.newpipe.extractor.stream.StreamType

enum class ThumbnailFramePosition(val value: String) {
    ORIGINAL("original"),
    BEGINNING("beginning"),
    MIDDLE("middle"),
    END("end");

    fun index(count: Long): Long = when (this) {
        MIDDLE -> (count.coerceAtLeast(1) - 1) / 2
        END -> count.coerceAtLeast(1) - 1
        else -> 0
    }

    companion object {
        fun from(value: String?) = entries.firstOrNull { it.value == value } ?: ORIGINAL
    }
}

/** Retain only the selected page/crop, not a video's potentially enormous list of storyboard URLs. */
internal data class ThumbnailStoryboardFrame(val url: String, val sheetWidth: Int, val left: Int, val top: Int, val width: Int, val height: Int)

internal object ThumbnailFramePolicy {
    const val MODE = "video_thumbnail_frame"
    const val UNMETERED = "video_thumbnail_frame_unmetered"

    fun eligible(type: StreamType, durationSeconds: Long): Boolean = durationSeconds > 0 && (type == StreamType.VIDEO_STREAM || type == StreamType.POST_LIVE_STREAM)

    // YouTube RSS has no duration. Its published frame URLs only need a video ID.
    fun eligibleStoredVideo(type: StreamType, durationSeconds: Long, youtube: Boolean): Boolean = eligible(type, durationSeconds) || (youtube && type == StreamType.VIDEO_STREAM && durationSeconds == -1L)

    fun localUriAllowed(value: String): Boolean = runCatching {
        val uri = URI(value)
        when (uri.scheme?.lowercase()) {
            "file" -> uri.host.isNullOrEmpty() && uri.path?.startsWith('/') == true
            "content" -> uri.host in setOf("media", "com.android.providers.media.documents", "com.android.externalstorage.documents", "com.android.providers.downloads.documents")
            else -> false
        }
    }.getOrDefault(false)

    fun select(frameset: Frameset, position: ThumbnailFramePosition): ThumbnailStoryboardFrame? {
        if (position == ThumbnailFramePosition.ORIGINAL || frameset.durationPerFrame <= 0 || frameset.totalCount <= 0 ||
            frameset.frameWidth !in 1..2048 || frameset.frameHeight !in 1..2048 ||
            frameset.framesPerPageX !in 1..100 || frameset.framesPerPageY !in 1..100
        ) {
            return null
        }
        val sheetWidth = frameset.frameWidth.toLong() * frameset.framesPerPageX
        val sheetHeight = frameset.frameHeight.toLong() * frameset.framesPerPageY
        if (sheetWidth > 8192 || sheetHeight > 8192) return null
        val perPage = frameset.framesPerPageX.toLong() * frameset.framesPerPageY
        val available = min(frameset.totalCount.toLong(), frameset.urls.size.toLong() * perPage)
        if (available <= 0) return null
        val frame = position.index(available)
        val url = frameset.urls.getOrNull((frame / perPage).toInt()) ?: return null
        if (url.length > 8192 || !isRemoteImage(url)) return null
        val withinPage = frame % perPage
        return ThumbnailStoryboardFrame(
            url,
            sheetWidth.toInt(),
            (withinPage % frameset.framesPerPageX).toInt() * frameset.frameWidth,
            (withinPage / frameset.framesPerPageX).toInt() * frameset.frameHeight,
            frameset.frameWidth,
            frameset.frameHeight
        )
    }

    private fun isRemoteImage(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme?.lowercase() in setOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null
    }.getOrDefault(false)
}
