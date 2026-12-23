package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonParser
import okhttp3.Call
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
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
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException
import org.schabi.newpipe.extractor.services.youtube.WatchDataCache
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.util.YoutubeReloadResponse

class YoutubeMediaRecoveryTest {
    private val previousDownloader = NewPipe.getDownloader()
    private val locale = NewPipe.getPreferredLocalization()
    private val country = NewPipe.getPreferredContentCountry()
    private val previousTokens = ServiceList.YouTube.tokens
    private val previousDislike = ServiceList.YouTube.isFetchDislike
    private val version = YoutubeParsingHelper::class.java.getDeclaredField("clientVersion").apply { isAccessible = true }
    private val timestamp = YoutubeJavaScriptPlayerManager::class.java.getDeclaredField("cachedLocalSignatureTimestamp").apply {
        isAccessible = true
    }
    private val oldVersion = version.get(null)
    private val oldTimestamp = timestamp.get(null)
    private val video = "wnj4d6YAs0E"
    private val url = "https://www.youtube.com/watch?v=$video"
    private val formats = listOf(136, 398, 397, 134, 243, 395, 160, 140, 251).joinToString { """{"itag":$it}""" }
    private val sabr = """"serverAbrStreamingUrl":"https://media.example/sabr","adaptiveFormats":[$formats]"""
    private val unavailable = """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"This video is not available"},"videoDetails":{"videoId":"$video"}}"""
    private val reload = """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"The page needs to be reloaded."}}"""
    private var web = reload
    private var watchCalls = 0
    private var watchPage = ""
    private var producer = unavailable
    private var producerCalls = 0
    private var failVr = false
    private var primary = player(sabr)
    private var webNonce: String? = null
    private val visitors = mutableListOf<String>()

    private fun player(data: String) = """{"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"$video","title":"Fixture"},"streamingData":{$data}}"""

    @Before
    fun setup() {
        version.set(null, "2.20261009.01.00")
        timestamp.set(null, 20001)
        ServiceList.YouTube.tokens = ""
        ServiceList.YouTube.isFetchDislike = false
        NewPipe.init(object : Downloader() {
            override fun execute(request: Request): Response {
                if (request.url() == url) {
                    watchCalls++
                    return Response(200, "fixture", emptyMap(), watchPage, watchPage.encodeToByteArray(), url)
                }
                val json = JsonParser.`object`().from(requireNotNull(request.dataToSend()).decodeToString())
                val client = json.getObject("context").getObject("client").getString("clientName")
                val body = when {
                    request.url().contains("/visitor_id?") -> {
                        visitors.add(client)
                        if (client == "ANDROID_VR" && failVr) throw java.io.IOException("visitor unavailable")
                        """{"responseContext":{"visitorData":"fixture-visitor-data"}}"""
                    }

                    request.url().contains("/reel/reel_item_watch?") -> """{"playerResponse":$primary}"""

                    request.url().contains("/next?") -> """{"contents":{},"responseContext":{"visitorData":"fixture-visitor-data"}}"""

                    client == "VISIONOS" -> unavailable

                    client == "ANDROID_VR" -> vr

                    client == "IOS" -> other

                    client == "IOS_PRODUCER" -> {
                        producerCalls++
                        assertFalse(request.followRedirects())
                        assertEquals(video, json.getString("videoId"))
                        assertEquals("POST", request.httpMethod())
                        assertFalse(request.headers().keys.any { it.equals("Authorization", true) || it.equals("Cookie", true) })
                        producer
                    }

                    client == "WEB" && request.url().contains("streamingData") -> {
                        webNonce = json.getString("cpn")
                        assertEquals(20001, json.getObject("playbackContext").getObject("contentPlaybackContext").getInt("signatureTimestamp"))
                        web
                    }

                    client == "WEB" -> if (json.has("cpn")) other else reload

                    else -> """{"playabilityStatus":{"status":"LOGIN_REQUIRED"}}"""
                }
                return Response(200, "fixture", mapOf("Content-Type" to listOf("application/json")), body, body.encodeToByteArray(), request.url())
            }

            override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall {
                callback.onSuccess(execute(request))
                return CancellableCall(mock(Call::class.java)).apply { setFinished() }
            }
        })
    }

    @After
    fun restore() {
        version.set(null, oldVersion)
        timestamp.set(null, oldTimestamp)
        ServiceList.YouTube.tokens = previousTokens
        ServiceList.YouTube.isFetchDislike = previousDislike
        NewPipe.init(previousDownloader, locale, country)
    }

    private fun fetch() = YoutubeStreamExtractor(
        ServiceList.YouTube,
        ServiceList.YouTube.streamLHFactory.fromUrl(url),
        WatchDataCache()
    ).apply { fetchPage() }

    private var vr = unavailable
    private var other = player(sabr)

    @Test
    fun retainVideo() {
        primary = player(""""formats":[{"itag":18,"url":"https://media.example/muxed?id=1"}]""")
        vr = player(""""adaptiveFormats":[{"itag":140,"url":"https://media.example/audio?id=1","audioSampleRate":"44100","audioChannels":2}]""")
        val ex = fetch()
        assertEquals(1, ex.videoStreams.size)
    }

    @Test
    fun ignoreDifferentVideoRestriction() {
        web = """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm your age"},"videoDetails":{"videoId":"jNQXAC9IVRw"}}"""
        assertThrows(ContentNotSupportedException::class.java) { fetch() }
    }

    @Test
    fun noEndpoint() {
        primary = player(""""adaptiveFormats":[{"itag":999999,"url":"https://media.example/new"}]""")
        other = primary
        web = primary
        val error = assertThrows(ContentNotSupportedException::class.java) { fetch() }
        assertFalse(YoutubeReloadResponse.isTransientSabrOnly(error))
    }

    @Test
    fun partialMetadata() {
        web = player(""""adaptiveFormats":[{"itag":134,"url":"https://media.example/video?id=1","height":360,"width":640,"fps":30},{"itag":140,"url":"https://media.example/audio?id=1","audioSampleRate":"bad"}]""")
        assertEquals(1, fetch().videoOnlyStreams.size)
    }

    @Test
    fun webRecoverySuppliesSeparateVideoAndAudioWithTheCorrectNonce() {
        web = player(
            """"adaptiveFormats":[
               {"itag":134,"url":"https://media.example/video?id=1","height":360,"width":640,"fps":30},
               {"itag":140,"url":"https://media.example/audio?id=1","audioSampleRate":"44100","audioChannels":2}
               ]"""
        )
        val extractor = fetch()
        assertEquals(0, watchCalls)
        assertTrue(visitors.contains("ANDROID_VR"))
        assertFalse(webNonce.isNullOrBlank())
        assertTrue(extractor.videoOnlyStreams.single().content.startsWith("https://media.example/video?id=1&cpn=$webNonce"))
        assertTrue(extractor.audioStreams.single().content.startsWith("https://media.example/audio?id=1&cpn=$webNonce"))
    }

    @Test
    fun unsupportedOffersDoNotBecomeDownloadUrlsOrGenericReloadErrors() {
        val error = assertThrows(ContentNotSupportedException::class.java) { fetch() }
        assertTrue(YoutubeReloadResponse.isTransientSabrOnly(error))
        assertFalse(webNonce.isNullOrBlank())
    }

    @Test
    fun wrongVideoCannotSupplyDownloadUrls() {
        web = player(""""formats":[{"itag":18,"url":"https://media.example/wrong"}]""").replace(video, "jNQXAC9IVRw")
        assertThrows(ContentNotSupportedException::class.java) { fetch() }
    }

    @Test
    fun explicitRestrictionWinsOverSabr() {
        web = """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm your age"}}"""
        assertThrows(AgeRestrictedContentException::class.java) { fetch() }
        assertEquals(0, watchCalls)
    }

    @Test
    fun failedVrVisitorDoesNotStopOtherClients() {
        failVr = true
        web = player(""""formats":[{"itag":18,"url":"https://media.example/web?id=1"}]""")
        assertTrue(fetch().videoStreams.single().content.startsWith("https://media.example/web?id=1&cpn="))
    }

    @Test
    fun unavailablePrimaryWithMatchingSabrOfferRetainsSpecificFailure() {
        primary = unavailable
        val error = assertThrows(ContentNotSupportedException::class.java) { fetch() }
        assertTrue(YoutubeReloadResponse.isTransientSabrOnly(error))
    }

    @Test
    fun unsupportedUrlBesideSabrFormatsCannotSuppressWebRecovery() {
        primary = player("""$sabr,"formats":[{"itag":999999,"url":"https://media.example/unsupported"}]""")
        web = player(""""formats":[{"itag":18,"url":"https://media.example/playable?id=1"}]""")
        assertTrue(fetch().videoStreams.single().content.startsWith("https://media.example/playable?id=1&cpn="))
    }

    @Test
    fun misplacedAdaptiveTrackCannotBeOfferedAsACompleteDownload() {
        web = player(""""formats":[{"itag":134,"url":"https://media.example/video-only"}]""")
        assertThrows(ContentNotSupportedException::class.java) { fetch() }
    }

    @Test
    fun unsuccessfulVrDoesNotDiscardProgressiveMedia() {
        primary = player(""""formats":[{"itag":18,"url":"https://media.example/muxed?id=1"}]""")
        val extractor = fetch()
        assertTrue(extractor.videoStreams.single().content.startsWith("https://media.example/muxed?id=1&cpn="))
        assertEquals(null, webNonce)
    }

    @Test
    fun publicSabrPageRecoversOneConventionalPair() {
        watchPage = "<script>var ytInitialPlayerResponse = ${player(sabr)};</script>"
        val media = "https://rr1.googlevideo.com/videoplayback?c=IOS_PRODUCER"
        producer = player(
            """"adaptiveFormats":[
               {"itag":134,"url":"$media&itag=134","height":360,"width":640,"fps":30},
               {"itag":140,"url":"$media&itag=140","audioSampleRate":"44100","audioChannels":2}
               ]"""
        )
        val extractor = fetch()
        assertEquals(1, watchCalls)
        assertEquals(1, producerCalls)
        assertTrue(extractor.videoOnlyStreams.single().content.startsWith("$media&itag=134&cpn="))
        assertTrue(extractor.audioStreams.single().content.startsWith("$media&itag=140&cpn="))
        assertFalse(extractor.watchMediaOutcome.contains(media))
    }

    @Test
    fun producerForDifferentVideoCannotReplaceOriginalFailure() {
        watchPage = "<script>var ytInitialPlayerResponse = ${player(sabr)};</script>"
        producer = player(""""formats":[{"itag":18,"url":"https://rr1.googlevideo.com/videoplayback"}]""").replace(video, "jNQXAC9IVRw")
        val error = assertThrows(ContentNotSupportedException::class.java) { fetch() }
        assertTrue(YoutubeReloadResponse.isTransientSabrOnly(error))
        assertEquals(1, producerCalls)
    }
}
