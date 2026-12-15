/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.image

import java.net.URI

/** Numbered YouTube stills are approximate positions, not exact seek timestamps. */
internal object YoutubePublishedFrames {
    private val videoIdPattern = Regex("[A-Za-z0-9_-]{11}")
    private val youtubeHosts = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")
    private val videoPaths = setOf("shorts", "live", "embed", "v")

    data class Candidate(val url: String, val width: Int, val height: Int) {
        // Missing numbered images can return a small JPEG rather than an HTTP error.
        // Do not treat a decoded 120x90 placeholder as a high-resolution frame.
        fun accepts(actualWidth: Int, actualHeight: Int): Boolean = actualWidth == width && actualHeight == height
    }

    fun videoId(url: String): String? {
        if (url.length > 2048) return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null ||
            uri.port !in setOf(-1, 443)
        ) {
            return null
        }
        val host = uri.host?.lowercase() ?: return null
        val path = uri.rawPath ?: return null
        val segments = path.removePrefix("/").split('/')
        val id = when {
            host == "youtu.be" && segments.size == 1 -> segments.single()

            host in youtubeHosts && path == "/watch" -> {
                val values = uri.rawQuery.orEmpty().split('&').filter { it.substringBefore('=') == "v" }
                values.singleOrNull()?.substringAfter('=', "")
            }

            host in youtubeHosts && segments.size == 2 && segments[0] in videoPaths -> segments[1]

            else -> null
        }
        return id?.takeIf(videoIdPattern::matches)
    }

    fun candidates(url: String, position: ThumbnailFramePosition, quality: PreferredImageQuality): List<Candidate> {
        val id = videoId(url) ?: return emptyList()
        val number = when (position) {
            ThumbnailFramePosition.BEGINNING -> 1
            ThumbnailFramePosition.MIDDLE -> 2
            ThumbnailFramePosition.END -> 3
            ThumbnailFramePosition.ORIGINAL -> return emptyList()
        }
        if (quality == PreferredImageQuality.NONE) return emptyList()
        val root = "https://i.ytimg.com/vi/$id/"
        val maximum = Candidate("${root}maxres$number.jpg", 1280, 720)
        val high = Candidate("${root}hq$number.jpg", 480, 360)
        val medium = Candidate("${root}mq$number.jpg", 320, 180)
        return when (quality) {
            PreferredImageQuality.HIGH -> listOf(maximum, high, medium)
            PreferredImageQuality.LOW, PreferredImageQuality.MEDIUM -> listOf(medium, high)
            PreferredImageQuality.NONE -> emptyList()
        }
    }

    /** A failed or invalid response advances to the next quality; retirement stops the chain. */
    fun <T : Any> firstAvailable(candidates: List<Candidate>, active: () -> Boolean, load: (Candidate) -> T?): T? {
        for (candidate in candidates) {
            if (!active()) return null
            val result = load(candidate)
            if (!active()) return null
            if (result != null) return result
        }
        return null
    }
}
