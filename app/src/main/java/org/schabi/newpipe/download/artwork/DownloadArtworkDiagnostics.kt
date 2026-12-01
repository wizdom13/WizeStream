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
}
