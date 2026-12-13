package org.schabi.newpipe.util

import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException

/** Recognizes only the known transient reload response, not access restrictions. */
object YoutubeReloadResponse {
    private const val MESSAGE = "The page needs to be reloaded."

    @JvmStatic
    fun isTransient(error: ContentNotAvailableException?): Boolean {
        if (error == null || error.javaClass != ContentNotAvailableException::class.java ||
            error.cause != null
        ) {
            return false
        }
        val message = error.message?.trim() ?: return false
        return message.equals(MESSAGE, ignoreCase = true) ||
            message.equals("Got error: \"$MESSAGE\"", ignoreCase = true)
    }
}
