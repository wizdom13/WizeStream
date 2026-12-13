package org.schabi.newpipe.error

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.AntiBotException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ServiceTemporaryBlockedException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class AntiBotErrorInfoTest {
    @Test
    fun antiBotBlocksAreActionableButNotReportable() {
        val error = ErrorInfo(
            AntiBotException("Sign in to confirm you're not a bot"),
            UserAction.REQUESTED_STREAM,
            "https://www.youtube.com/watch?v=test",
            ServiceList.YouTube.serviceId
        )

        assertFalse(error.isReportable)
        assertTrue(error.isRetryable)
    }

    @Test
    fun wrappedAuthenticationRestrictionsRetainActionableClassification() {
        val block = AntiBotException("Sign in to confirm you're not a bot")
        val error = ErrorInfo(
            IllegalStateException("stream extraction failed", block),
            UserAction.REQUESTED_STREAM,
            "video",
            ServiceList.YouTube.serviceId
        )
        val context = RuntimeEnvironment.getApplication()
        assertEquals(
            context.getString(R.string.service_authentication_required_advice, "YouTube"),
            error.getMessage(context).toString().trimEnd()
        )
        assertFalse(error.isReportable)
        assertTrue(error.isRetryable)
    }

    @Test
    fun temporaryServiceBlocksRetainTheirSpecificAdvice() {
        val block = ServiceTemporaryBlockedException("temporarily blocked")
        val context = RuntimeEnvironment.getApplication()
        val service = ServiceList.BiliBili
        for (failure in listOf(block, IllegalStateException("request failed", block))) {
            val error = ErrorInfo(
                failure,
                UserAction.REQUESTED_CHANNEL,
                "channel",
                service.serviceId
            )
            assertEquals(
                context.getString(R.string.service_temporary_block, service.serviceInfo.name),
                error.getMessage(context).toString().trimEnd()
            )
            assertFalse(error.isReportable)
            assertTrue(error.isRetryable)
        }
    }

    @Test
    fun suppressedFallbackDiagnosticsDoNotHideAParserError() {
        val parsing = ExtractionException("Could not parse player response")
        parsing.addSuppressed(AntiBotException("Sign in to confirm you're not a bot"))
        val error = ErrorInfo(
            parsing,
            UserAction.REQUESTED_STREAM,
            "video",
            ServiceList.YouTube.serviceId
        )
        val context = RuntimeEnvironment.getApplication()
        assertEquals(
            context.getString(R.string.parsing_error),
            error.getMessage(context).toString().trimEnd()
        )
        assertTrue(error.isReportable)
    }
}
