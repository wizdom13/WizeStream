/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.ServiceTemporaryBlockedException
import org.schabi.newpipe.extractor.services.vimeo.VimeoApi
import org.schabi.newpipe.extractor.services.vimeo.VimeoPublicApi
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousApiException
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousBackend

/** Exercise the real downloader boundary; synthetic HTTP responses never contact a provider. */
class DownloaderRateLimitIntegrationTest {
    private var previousDownloader: Downloader? = null
    private val previousTransport = runCatching { DownloaderImpl.getInstance() }.getOrNull()
    private val previousBackend = InvidiousBackend.isEnabled()
    private val previousInstance = runCatching { InvidiousBackend.getInstance() }.getOrDefault("")
    private val previousLocalization = NewPipe.getPreferredLocalization()
    private val previousCountry = NewPipe.getPreferredContentCountry()
    private lateinit var previousTokenProvider: () -> String?
    private val clients = mutableListOf<OkHttpClient>()
    private val requests = mutableListOf<Request>()

    @Before
    fun prepare() {
        previousDownloader = NewPipe.getDownloader()
        previousTokenProvider = VimeoPublicApi.setTokenProvider { TOKEN }
        InvidiousBackend.configure(false, "")
    }

    @After
    fun restore() {
        clients.forEach {
            it.dispatcher.cancelAll()
            it.connectionPool.evictAll()
            it.dispatcher.executorService.shutdownNow()
        }
        VimeoPublicApi.setTokenProvider(previousTokenProvider)
        DownloaderImpl::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, previousTransport)
        InvidiousBackend.configure(previousBackend, previousInstance)
        NewPipe.init(previousDownloader, previousLocalization, previousCountry)
    }

    @Test
    fun vimeoApiRateLimitRetainsProviderGuidanceWithoutTokenOrResponseDisclosure() {
        val downloader = rateLimitedDownloader(body = """{"error":"private response $TOKEN"}""")
        val error = assertThrows(ServiceTemporaryBlockedException::class.java) {
            VimeoPublicApi.getJson("/videos?query=nature", downloader)
        }
        assertEquals("The Vimeo API request limit was reached; try again later", error.message)
        assertNull(error.cause)
        assertFalse(error.stackTraceToString().contains(TOKEN))
        assertFalse(error.stackTraceToString().contains("private response"))
        assertEquals("Bearer $TOKEN", requests.single().header("Authorization"))
        assertEquals("api.vimeo.com", requests.single().url.host)
        assertFalse(requests.single().url.toString().contains(TOKEN))
    }

    @Test
    fun anonymousVimeoRateLimitRemainsATemporaryProviderBlock() {
        val downloader = rateLimitedDownloader()
        for (url in listOf("https://vimeo.com/76979871", "https://player.vimeo.com/video/76979871")) {
            val error = assertThrows(ServiceTemporaryBlockedException::class.java) {
                VimeoApi.getResponse(url, downloader)
            }
            assertEquals("Vimeo temporarily limited requests; try again later", error.message)
            assertNull(error.cause)
        }
        assertTrue(requests.all { it.header("Authorization") == null })
    }

    @Test
    fun invidiousRateLimitReachesTheInstancesTypedErrorHandling() {
        InvidiousBackend.configure(true, "https://instance.example")
        NewPipe.init(rateLimitedDownloader(body = """{"error":"Too many requests"}"""))
        val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=BaW_jenozKc")
        val error = assertThrows(InvidiousApiException::class.java) { extractor.fetchPage() }
        assertEquals(429, error.status)
        assertTrue(error.message.orEmpty().contains("rate limiting"))
        assertTrue(error.message.orEmpty().contains("switch instance"))
        assertEquals("https://instance.example/api/v1/videos/BaW_jenozKc?local=true", requests.single().url.toString())
        assertNull(requests.single().header("Authorization"))
    }

    @Test
    fun nonYoutubeSyncAndStreamingResponsesPreserveStatusHeadersAndBody() {
        val downloader = rateLimitedDownloader(body = "rate limited")
        for (url in listOf(
            "https://api.vimeo.com/videos",
            "https://instance.example/api/v1/videos/test",
            "https://youtube.com.other.example/resource",
            "https://notyoutube.com/resource"
        )) {
            val response = downloader.get(url)
            assertEquals(429, response.responseCode())
            assertEquals("120", response.getHeader("Retry-After"))
            assertEquals("rate limited", response.responseBody())
            downloader.getStreaming(url, null, null).use { streaming ->
                assertEquals(429, streaming.responseCode())
                assertEquals("120", streaming.getHeader("Retry-After"))
                assertEquals("rate limited", streaming.body().bufferedReader().readText())
            }
        }
    }

    @Test
    fun asynchronousNonYoutubeRateLimitsRemainResponses() {
        val outcome = asynchronous(rateLimitedDownloader(), "https://api.vimeo.com/videos")
        assertNull(outcome.second)
        assertEquals(429, outcome.first?.responseCode())
        assertEquals("120", outcome.first?.getHeader("Retry-After"))
    }

    @Test
    fun directYoutubeChallengesArePreservedAcrossSyncStreamingAndAsyncCalls() {
        val downloader = rateLimitedDownloader()
        for (url in listOf(
            "https://www.youtube.com/watch?v=BaW_jenozKc",
            "https://music.youtube.com/search?q=test",
            "https://youtubei.googleapis.com/youtubei/v1/player",
            "https://youtu.be/BaW_jenozKc"
        )) {
            val error = assertThrows(ReCaptchaException::class.java) { downloader.get(url) }
            assertEquals(url, error.challengeUrl)
            val streamingError = assertThrows(ReCaptchaException::class.java) { downloader.getStreaming(url, null, null) }
            assertEquals(url, streamingError.challengeUrl)
            val outcome = asynchronous(downloader, url)
            assertNull(outcome.first)
            assertTrue(outcome.second is ReCaptchaException)
            assertEquals(url, (outcome.second as ReCaptchaException).challengeUrl)
        }
    }

    @Test
    fun classificationUsesTheFinalHostAndPreservesOnlyYoutubeGoogleChallengeRedirects() {
        val youtubeUrl = "https://www.youtube.com/watch?v=BaW_jenozKc"
        assertEquals(429, rateLimitedDownloader(finalUrl = "https://other.example/limited").get(youtubeUrl).responseCode())
        val googleChallenge = rateLimitedDownloader(finalUrl = "https://www.google.com/sorry/index")
        assertEquals(youtubeUrl, assertThrows(ReCaptchaException::class.java) { googleChallenge.get(youtubeUrl) }.challengeUrl)
        assertEquals(429, googleChallenge.get("https://other.example/resource").responseCode())
        assertEquals(429, rateLimitedDownloader(finalUrl = "https://www.google.com/other").get(youtubeUrl).responseCode())
    }

    private fun rateLimitedDownloader(body: String = "rate limited", finalUrl: String? = null): DownloaderImpl = DownloaderImpl.init(
        OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            Response.Builder()
                .request(finalUrl?.let { chain.request().newBuilder().url(it).build() } ?: chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(429)
                .message("Too Many Requests")
                .header("Retry-After", "120")
                .body(body.toResponseBody())
                .build()
        }
    ).also { clients += it.client }

    private fun asynchronous(downloader: DownloaderImpl, url: String): Pair<org.schabi.newpipe.extractor.downloader.Response?, Exception?> {
        val finished = CountDownLatch(1)
        val response = AtomicReference<org.schabi.newpipe.extractor.downloader.Response?>()
        val failure = AtomicReference<Exception?>()
        val call = downloader.getAsync(
            url,
            object : Downloader.AsyncCallback {
                override fun onSuccess(value: org.schabi.newpipe.extractor.downloader.Response) {
                    response.set(value)
                    finished.countDown()
                }

                override fun onError(error: Exception) {
                    failure.set(error)
                    finished.countDown()
                }
            }
        )
        assertTrue("The synthetic response must finish without network access", finished.await(5, TimeUnit.SECONDS))
        assertTrue(call.awaitFinished(5, TimeUnit.SECONDS))
        return response.get() to failure.get()
    }

    companion object {
        private const val TOKEN = "test-public-api-token"
    }
}
