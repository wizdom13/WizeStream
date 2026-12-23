package org.schabi.newpipe.error

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class YoutubeSabrErrorTest {
    private val url = "https://www.youtube.com/watch?v=wnj4d6YAs0E"
    private val sabr = "YouTube returned SABR-only streaming data without usable stream URLs. " +
        "This stream is not supported by this WizeStream build."

    private fun error(reason: String, request: String) = ErrorInfo(
        ContentNotSupportedException(reason),
        UserAction.REQUESTED_STREAM,
        request,
        ServiceList.YouTube.serviceId
    )

    @Test
    fun onlyCanonicalVideoUrlIsOfferedForExternalPlayback() {
        val info = error(sabr, "$url&list=private")
        assertEquals(url, info.youtubeWatchUrl())
        assertTrue(info.isRetryable)
        assertFalse(info.isReportable)
        assertNull(error(sabr, "invalid").youtubeWatchUrl())
        assertNull(error("Other unsupported content", url).youtubeWatchUrl())
    }
}
