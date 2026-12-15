package org.schabi.newpipe.util

import java.util.concurrent.Callable
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ParsingException

/** Recognizes bounded, transient YouTube playback responses, not access restrictions. */
object YoutubeReloadResponse {
    private const val RELOAD_MESSAGE = "The page needs to be reloaded."
    private const val SABR_ONLY_MESSAGE =
        "YouTube returned SABR-only streaming data without usable stream URLs. " +
            "This stream is not supported by this WizeStream build."

    internal const val RETRY_FAILED_DIAGNOSTIC =
        "YouTube extraction: one retry attempted after a transient playback response; retry failed."

    @JvmStatic
    fun shouldRetry(serviceId: Int, error: ExtractionException?): Boolean {
        return serviceId == ServiceList.YouTube.serviceId &&
            (isTransient(error as? ContentNotAvailableException) || isTransientSabrOnly(error)) &&
            !Thread.currentThread().isInterrupted
    }

    /** Keep the final failure authoritative; report only a fixed marker, not first-attempt data. */
    @JvmStatic
    @Throws(Exception::class)
    fun <T> fetchWithRetry(serviceId: Int, request: Callable<T>, onRetry: Runnable): T {
        try {
            return request.call()
        } catch (error: ExtractionException) {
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
        return message.equals(RELOAD_MESSAGE, ignoreCase = true) ||
            message.equals("Got error: \"$RELOAD_MESSAGE\"", ignoreCase = true)
    }

    @JvmStatic
    fun isTransientSabrOnly(error: ExtractionException?): Boolean {
        return error?.javaClass == ContentNotSupportedException::class.java &&
            error.cause == null && error.message?.trim() == SABR_ONLY_MESSAGE
    }
}
