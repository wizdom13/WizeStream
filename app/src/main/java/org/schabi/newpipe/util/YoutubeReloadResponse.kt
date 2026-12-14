package org.schabi.newpipe.util

import java.util.concurrent.Callable
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ParsingException

/** Recognizes only the known transient reload response, not access restrictions. */
object YoutubeReloadResponse {
    private const val MESSAGE = "The page needs to be reloaded."

    internal const val RETRY_FAILED_DIAGNOSTIC =
        "YouTube extraction: one retry attempted after a transient reload response; retry failed."

    @JvmStatic
    fun shouldRetry(serviceId: Int, error: ContentNotAvailableException?): Boolean {
        return serviceId == ServiceList.YouTube.serviceId && isTransient(error) && !Thread.currentThread().isInterrupted
    }

    /** Keep the final failure authoritative; report only a fixed marker, not first-attempt data. */
    @JvmStatic
    @Throws(Exception::class)
    fun <T> fetchWithRetry(serviceId: Int, request: Callable<T>, onRetry: Runnable): T {
        try {
            return request.call()
        } catch (error: ContentNotAvailableException) {
            if (!shouldRetry(serviceId, error)) throw error
            onRetry.run()
            // A cancellation may arrive while notifying the retry observer.
            // Do not start another extraction after the worker has been interrupted.
            if (Thread.currentThread().isInterrupted) throw error
        }
        try {
            return request.call()
        } catch (error: Exception) {
            error.addSuppressed(ParsingException(RETRY_FAILED_DIAGNOSTIC))
            throw error
        }
    }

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
