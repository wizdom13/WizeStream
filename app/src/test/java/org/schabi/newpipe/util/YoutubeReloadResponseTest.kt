package org.schabi.newpipe.util

import java.util.concurrent.Callable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.AntiBotException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException

class YoutubeReloadResponseTest {
    private val youtube = ServiceList.YouTube.serviceId
    private val sabrOnly =
        "YouTube returned SABR-only streaming data without usable stream URLs. " +
            "This stream is not supported by this WizeStream build."

    @Test
    fun successfulFirstAttemptDoesNotRetry() {
        var calls = 0
        var retries = 0
        val result = YoutubeReloadResponse.fetchWithRetry(
            youtube,
            Callable {
                calls++
                "first"
            },
            Runnable { retries++ }
        )
        assertEquals("first", result)
        assertEquals(1, calls)
        assertEquals(0, retries)
    }

    @Test
    fun exactWrappedReloadResponseRetriesOnceAndCanRecover() {
        var calls = 0
        var retries = 0
        val result = YoutubeReloadResponse.fetchWithRetry(
            youtube,
            Callable {
                calls++
                if (calls == 1) throw ContentNotAvailableException("Got error: \"The page needs to be reloaded.\"")
                "recovered"
            },
            Runnable { retries++ }
        )
        assertEquals("recovered", result)
        assertEquals(2, calls)
        assertEquals(1, retries)
    }

    @Test
    fun exactSabrOnlyResponseRetriesOnceAndCanRecover() {
        var calls = 0
        var retries = 0
        val result = YoutubeReloadResponse.fetchWithRetry(
            youtube,
            Callable {
                calls++
                if (calls == 1) throw ContentNotSupportedException(sabrOnly)
                "recovered"
            },
            Runnable { retries++ }
        )
        assertEquals("recovered", result)
        assertEquals(2, calls)
        assertEquals(1, retries)
    }

    @Test
    fun repeatedReloadFailureKeepsFinalErrorAndOnlyFixedDiagnostic() {
        val first = ContentNotAvailableException("The page needs to be reloaded.")
        first.addSuppressed(ParsingException("First-attempt private data"))
        val second = ContentNotAvailableException("The page needs to be reloaded.")
        val existing = ParsingException("Existing second-attempt diagnostic")
        second.addSuppressed(existing)
        var calls = 0
        var retries = 0
        val failure = runCatching {
            YoutubeReloadResponse.fetchWithRetry(
                youtube,
                Callable<String> {
                    calls++
                    throw if (calls == 1) first else second
                },
                Runnable { retries++ }
            )
        }.exceptionOrNull()
        assertSame(second, failure)
        assertEquals(2, calls)
        assertEquals(1, retries)
        assertEquals(2, second.suppressed.size)
        assertSame(existing, second.suppressed[0])
        assertEquals(YoutubeReloadResponse.RETRY_FAILED_DIAGNOSTIC, second.suppressed[1].message)
        assertFalse(second.stackTraceToString().contains("First-attempt private data"))
    }

    @Test
    fun retryEndingInAuthenticationChallengePreservesTheChallenge() {
        val challenge = AntiBotException("Sign in required")
        var calls = 0
        val failure = runCatching {
            YoutubeReloadResponse.fetchWithRetry(
                youtube,
                Callable<String> {
                    calls++
                    if (calls == 1) throw ContentNotAvailableException("The page needs to be reloaded.")
                    throw challenge
                },
                Runnable {}
            )
        }.exceptionOrNull()
        assertSame(challenge, failure)
        assertEquals(2, calls)
        assertEquals(YoutubeReloadResponse.RETRY_FAILED_DIAGNOSTIC, challenge.suppressed.single().message)
    }

    @Test
    fun unrelatedServicesRestrictionsAndInterruptedThreadsDoNotRetry() {
        assertNotRetried(youtube + 1, ContentNotAvailableException("The page needs to be reloaded."))
        assertNotRetried(youtube + 1, ContentNotSupportedException(sabrOnly))
        assertNotRetried(youtube, PrivateContentException("The page needs to be reloaded."))
        assertNotRetried(youtube, AntiBotException("Sign in required"))
        assertNotRetried(youtube, ContentNotAvailableException("The page needs to be reloaded.", SecurityException()))
        assertNotRetried(youtube, ContentNotSupportedException("Unrelated unsupported content"))
        Thread.currentThread().interrupt()
        try {
            assertNotRetried(youtube, ContentNotAvailableException("The page needs to be reloaded."))
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun interruptionDuringRetryNotificationPreventsSecondRequest() {
        val first = ContentNotAvailableException("The page needs to be reloaded.")
        var calls = 0
        var retries = 0
        try {
            val failure = runCatching {
                YoutubeReloadResponse.fetchWithRetry(
                    youtube,
                    Callable<String> {
                        calls++
                        throw first
                    },
                    Runnable {
                        retries++
                        Thread.currentThread().interrupt()
                    }
                )
            }.exceptionOrNull()
            assertSame(first, failure)
            assertEquals(1, calls)
            assertEquals(1, retries)
            assertTrue(Thread.currentThread().isInterrupted)
            assertTrue(first.suppressed.isEmpty())
        } finally {
            Thread.interrupted()
        }
    }

    private fun assertNotRetried(serviceId: Int, error: Exception) {
        var calls = 0
        var retries = 0
        val failure = runCatching {
            YoutubeReloadResponse.fetchWithRetry(
                serviceId,
                Callable<String> {
                    calls++
                    throw error
                },
                Runnable { retries++ }
            )
        }.exceptionOrNull()
        assertSame(error, failure)
        assertEquals(1, calls)
        assertEquals(0, retries)
        assertTrue(error.suppressed.isEmpty())
    }

    @Test
    fun recognizesBothExactReloadMessages() {
        assertTrue(
            YoutubeReloadResponse.isTransient(
                ContentNotAvailableException("The page needs to be reloaded.")
            )
        )
        assertTrue(
            YoutubeReloadResponse.isTransient(
                ContentNotAvailableException("Got error: \"The page needs to be reloaded.\"")
            )
        )
    }

    @Test
    fun recognizesOnlyTheExactSabrOnlyFailure() {
        assertTrue(YoutubeReloadResponse.isTransientSabrOnly(ContentNotSupportedException(sabrOnly)))
        assertFalse(YoutubeReloadResponse.isTransientSabrOnly(null))
        assertFalse(
            YoutubeReloadResponse.isTransientSabrOnly(
                ContentNotSupportedException(sabrOnly, SecurityException())
            )
        )
        assertFalse(
            YoutubeReloadResponse.isTransientSabrOnly(
                object : ContentNotSupportedException(sabrOnly) {}
            )
        )
        assertFalse(
            YoutubeReloadResponse.isTransientSabrOnly(
                ContentNotSupportedException("This stream is not supported")
            )
        )
    }

    @Test
    fun rejectsRestrictionsAndUnrelatedFailures() {
        assertFalse(YoutubeReloadResponse.isTransient(null))
        assertFalse(
            YoutubeReloadResponse.isTransient(
                ContentNotAvailableException("Login required")
            )
        )
        assertFalse(
            YoutubeReloadResponse.isTransient(
                ContentNotAvailableException("The page needs to be reloaded.", SecurityException())
            )
        )
        assertFalse(
            YoutubeReloadResponse.isTransient(
                object : ContentNotAvailableException("The page needs to be reloaded.") {}
            )
        )
    }
}
