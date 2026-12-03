/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download.artwork

import android.util.Log

/** Nonfatal artwork diagnostics without media titles, URLs, local paths or exception messages. */
object DownloadArtworkDiagnostics {
    const val TAG = "AudioArtwork"

    fun report(reason: String, error: Throwable? = null, httpStatus: Int? = null) {
        val details = buildString {
            append("Optional audio artwork: ")
            append(reason)
            httpStatus?.let { append(" (HTTP ").append(it).append(')') }
            error?.let { append(" [").append(it.javaClass.simpleName).append(']') }
        }
        Log.w(TAG, details)
    }

    /** Only fixed categories are logged; response headers can contain arbitrary private text. */
    fun reportImage(reason: String, detectedMime: String?, responseMime: String?, error: Throwable? = null) {
        report("$reason (detected=${mimeCategory(detectedMime)}, response=${mimeCategory(responseMime)})", error)
    }

    private fun mimeCategory(value: String?): String = when (val mime = value?.substringBefore(';')?.trim()?.lowercase(java.util.Locale.ROOT)) {
        null, "" -> "unknown"

        "image/jpeg", "image/jpg" -> "jpeg"

        "image/png" -> "png"

        "image/webp" -> "webp"

        "image/gif" -> "gif"

        "image/avif" -> "avif"

        "image/heif", "image/heic" -> "heif"

        "image/bmp", "image/x-ms-bmp" -> "bmp"

        "text/html", "application/xhtml+xml" -> "html"

        "application/json" -> "json"

        "application/octet-stream" -> "binary"

        else -> when {
            mime.startsWith("image/") -> "other-image"
            mime.startsWith("text/") -> "text"
            else -> "other"
        }
    }
}
