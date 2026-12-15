package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonObject
import java.util.concurrent.Callable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.util.YoutubeReloadResponse

class YoutubePlayabilityRecheckTest {
    private val reload = JsonObject().apply {
        put("status", "ERROR")
        put("reason", "The page needs to be reloaded.")
    }
    private val ok = JsonObject().apply { put("status", "OK") }

    @Test
    fun metadataOnlySuccessKeepsTheSingleFullExtractionRetry() {
        var calls = 0
        val result = YoutubeReloadResponse.fetchWithRetry(
            ServiceList.YouTube.serviceId,
            Callable {
                if (++calls == 1) {
                    val selected = YoutubePlayabilityRecheck.selectStatus(reload, ok, false)
                    throw ContentNotAvailableException(selected.getString("reason"))
                }
                "playable"
            },
            Runnable {}
        )
        assertEquals(2, calls)
        assertEquals("playable", result)
        assertSame(reload, YoutubePlayabilityRecheck.selectStatus(reload, JsonObject(), false))
    }

    @Test
    fun mediaAndExplicitRestrictionsKeepTheirExistingPrecedence() {
        val restricted = JsonObject().apply { put("status", "LOGIN_REQUIRED") }
        assertSame(restricted, YoutubePlayabilityRecheck.selectStatus(reload, restricted, false))
        assertSame(ok, YoutubePlayabilityRecheck.selectStatus(reload, ok, true))
        val other = JsonObject().apply { put("status", "UNPLAYABLE") }
        assertSame(ok, YoutubePlayabilityRecheck.selectStatus(other, ok, false))
    }
}
