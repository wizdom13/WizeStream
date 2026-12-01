/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonParser
import java.net.SocketTimeoutException
import okhttp3.Call
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.services.youtube.WatchDataCache
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.stream.StreamType

/** Runs the complete client-selection path without contacting YouTube. */
class YoutubeLiveManifestDiscoveryTest {
    private val previousDownloader = NewPipe.getDownloader()
    private val previousLocalization = NewPipe.getPreferredLocalization()
    private val previousCountry = NewPipe.getPreferredContentCountry()
    private val previousTokens = ServiceList.YouTube.tokens
    private val previousDislike = ServiceList.YouTube.isFetchDislike
    private val versionField = YoutubeParsingHelper::class.java.getDeclaredField("clientVersion").apply { isAccessible = true }
    private var previousVersion: Any? = null
    private var primaryBody = player(HLS_DATA)
    private var visionBody = player(DASH_DATA, title = "Optional live response")
    private var failVision = false
    private var visionRequests = 0
    private val requests = mutableListOf<Request>()

    @Before
    fun setUp() {
        previousVersion = versionField.get(null)
        versionField.set(null, "2.20261009.01.00")
        ServiceList.YouTube.tokens = ""
        ServiceList.YouTube.isFetchDislike = false
        NewPipe.init(object : Downloader() {
            override fun execute(request: Request): Response {
                requests += request
                val body = when {
                    request.url().contains("/visitor_id?") -> """{"responseContext":{"visitorData":"fixture-visitor"}}"""
                    request.url().contains("/reel/reel_item_watch?") -> """{"playerResponse":$primaryBody}"""
                    else -> throw AssertionError("Unexpected synchronous fixture request: ${request.url()}")
                }
                return response(request, body)
            }

            override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall {
                requests += request
                val client = JsonParser.`object`().from(requireNotNull(request.dataToSend()).decodeToString())
                    .getObject("context").getObject("client").getString("clientName")
                val body = when {
                    request.url().contains("/visitor_id?") -> """{"responseContext":{"visitorData":"fixture-visitor"}}"""

                    request.url().contains("/player?") && client == "VISIONOS" -> {
                        visionRequests++
                        if (failVision) {
                            callback.onError(SocketTimeoutException("optional fixture timeout"))
                            return CancellableCall(mock(Call::class.java)).apply { setFinished() }
                        }
                        visionBody
                    }

                    request.url().contains("/player?") -> primaryBody

                    request.url().contains("/next?") -> """{"contents":{},"responseContext":{"visitorData":"fixture-visitor"}}"""

                    else -> throw AssertionError("Unexpected asynchronous fixture request: ${request.url()}")
                }
                callback.onSuccess(response(request, body))
                return CancellableCall(mock(Call::class.java)).apply { setFinished() }
            }
        })
    }

    @After
    fun tearDown() {
        versionField.set(null, previousVersion)
        ServiceList.YouTube.tokens = previousTokens
        ServiceList.YouTube.isFetchDislike = previousDislike
        NewPipe.init(previousDownloader, previousLocalization, previousCountry)
    }

    @Test
    fun playableHlsStillDiscoversTheOptionalLiveDashWindow() {
        visionBody = player("$DASH_DATA,\"hlsManifestUrl\":\"https://manifest.googlevideo.com/optional.m3u8\"")
        val extractor = fetch()
        assertEquals(1, visionRequests)
        assertEquals("$DASH?mpd_version=7", extractor.dashMpdUrl)
        assertEquals(HLS, extractor.hlsUrl)
        assertEquals(StreamType.LIVE_STREAM, extractor.streamType)
        assertEquals("Primary live response", extractor.name)
        val optionalRequests = requests.filter { request ->
            JsonParser.`object`().from(requireNotNull(request.dataToSend()).decodeToString())
                .getObject("context").getObject("client").getString("clientName") == "VISIONOS"
        }
        assertEquals(2, optionalRequests.size)
        assertTrue(optionalRequests.all { request -> request.headers().keys.none { it.equals("Cookie", true) || it.equals("Authorization", true) } })
        // Existing WEB metadata calls retain their anonymous consent cookie.
        assertTrue(requests.all { request -> request.headers().keys.none { it.equals("Authorization", true) } })
        assertTrue(requests.flatMap { it.headers()["Cookie"].orEmpty() }.all { it == YoutubeParsingHelper.generateConsentCookie() })
    }

    @Test
    fun optionalClientTimeoutKeepsTheAlreadyPlayableHls() {
        failVision = true
        val extractor = fetch()
        assertEquals(1, visionRequests)
        assertEquals(HLS, extractor.hlsUrl)
        assertEquals("", extractor.dashMpdUrl)
        assertEquals(StreamType.LIVE_STREAM, extractor.streamType)
        assertTrue(extractor.errors.any { it.cause is SocketTimeoutException })
    }

    @Test
    fun optionalClientWithoutDvrKeepsLivePlaybackWithoutMoreFallbacks() {
        visionBody = player(HLS_DATA)
        val extractor = fetch()
        assertEquals(1, visionRequests)
        assertEquals(HLS, extractor.hlsUrl)
        assertEquals("", extractor.dashMpdUrl)
    }

    @Test
    fun optionalResponseForAnotherVideoCannotSupplyItsManifest() {
        visionBody = player(DASH_DATA).replace(VIDEO, "other-video")
        val extractor = fetch()
        assertEquals(1, visionRequests)
        assertEquals("", extractor.dashMpdUrl)
        assertEquals(HLS, extractor.hlsUrl)
        assertEquals("Primary live response", extractor.name)
    }

    @Test
    fun unplayableOptionalResponseCannotSupplyItsManifest() {
        visionBody = player(DASH_DATA).replace("\"status\":\"OK\"", "\"status\":\"UNPLAYABLE\"")
        val extractor = fetch()
        assertEquals(1, visionRequests)
        assertEquals("", extractor.dashMpdUrl)
        assertEquals(HLS, extractor.hlsUrl)
        assertEquals(StreamType.LIVE_STREAM, extractor.streamType)
    }

    @Test
    fun liveResponseWithDashDoesNotMakeAnExtraClientRequest() {
        primaryBody = player("$HLS_DATA,$DASH_DATA")
        val extractor = fetch()
        assertEquals(0, visionRequests)
        assertEquals("$DASH?mpd_version=7", extractor.dashMpdUrl)
    }

    @Test
    fun ordinaryVideoDoesNotMakeAnExtraLiveClientRequest() {
        primaryBody = player(""""adaptiveFormats":[{"itag":140,"url":"https://rr.example.googlevideo.com/video"}]""", live = false)
        val extractor = fetch()
        assertEquals(0, visionRequests)
        assertEquals(StreamType.VIDEO_STREAM, extractor.streamType)
        assertEquals("", extractor.dashMpdUrl)
    }

    @Test
    fun archivedLiveResponseDoesNotMakeAnExtraLiveClientRequest() {
        primaryBody = player(HLS_DATA).replace("\"videoDetails\":{", "\"videoDetails\":{\"isPostLiveDvr\":true,")
        val extractor = fetch()
        assertEquals(0, visionRequests)
        assertEquals(StreamType.POST_LIVE_STREAM, extractor.streamType)
    }

    private fun fetch(): YoutubeStreamExtractor = YoutubeStreamExtractor(
        ServiceList.YouTube,
        ServiceList.YouTube.streamLHFactory.fromUrl("https://www.youtube.com/watch?v=$VIDEO"),
        WatchDataCache()
    ).apply { fetchPage() }

    private fun response(request: Request, body: String) = Response(
        200,
        "fixture",
        mapOf("Content-Type" to listOf("application/json")),
        body,
        body.encodeToByteArray(),
        request.url()
    )

    private fun player(data: String, live: Boolean = true, title: String = "Primary live response"): String = """{"playabilityStatus":{"status":"OK"${if (live) ",\"liveStreamability\":{}" else ""}},"videoDetails":{"videoId":"$VIDEO","title":"$title","author":"Fixture channel"},"streamingData":{$data}}"""

    private companion object {
        const val VIDEO = "LWQUdKwde74"
        const val HLS = "https://manifest.googlevideo.com/live/fixture.m3u8"
        const val DASH = "https://manifest.googlevideo.com/live/fixture.mpd"
        const val HLS_DATA = "\"hlsManifestUrl\":\"$HLS\""
        const val DASH_DATA = "\"dashManifestUrl\":\"$DASH\""
    }
}
