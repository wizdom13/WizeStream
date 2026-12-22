package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import java.util.concurrent.Callable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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
    fun reloadCanRecoverOnlyMatchingPlayableMedia() {
        val format = JsonObject().apply { put("itag", 18) }
        val data = JsonObject().apply {
            put("serverAbrStreamingUrl", "https://example.org/sabr")
            put("formats", JsonArray().apply { add(format) })
        }
        val response = JsonObject().apply {
            put("playabilityStatus", ok)
            put("videoDetails", JsonObject().apply { put("videoId", "requested") })
            put("streamingData", data)
        }
        assertTrue(YoutubePlayabilityRecheck.shouldRequestMedia(reload, false))
        assertFalse(YoutubePlayabilityRecheck.canRecover(response, "requested"))
        format["url"] = "https://example.org/media"
        assertTrue(YoutubePlayabilityRecheck.canRecover(response, "requested"))
        assertFalse(YoutubePlayabilityRecheck.canRecover(response, "different"))
        format["itag"] = 999999
        assertFalse(YoutubePlayabilityRecheck.canRecover(response, "requested"))
        format["itag"] = 18
        response["playabilityStatus"] = JsonObject().apply { put("status", "LOGIN_REQUIRED") }
        assertFalse(YoutubePlayabilityRecheck.canRecover(response, "requested"))
        assertFalse(YoutubePlayabilityRecheck.shouldRequestMedia(response.getObject("playabilityStatus"), true))
    }

    @Test
    fun webReloadAfterUnavailableAndroidResponseStillGetsOneRetry() {
        val unavailable = JsonObject().apply {
            put("status", "UNPLAYABLE")
            put("reason", "This video is not available")
        }
        assertTrue(YoutubePlayabilityRecheck.shouldRequestMedia(unavailable, true))
        assertFalse(YoutubePlayabilityRecheck.shouldRequestMedia(unavailable, false))
        assertSame(reload, YoutubePlayabilityRecheck.selectStatus(unavailable, reload, false))
        unavailable["reason"] = "This video is only available for members of the channel"
        assertFalse(YoutubePlayabilityRecheck.shouldRequestMedia(unavailable, true))
    }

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
