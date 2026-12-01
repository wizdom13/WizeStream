/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import java.io.ByteArrayInputStream
import java.io.InterruptedIOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.downloader.StreamingResponse
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.ServiceTemporaryBlockedException
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.search.filter.FilterItem
import org.schabi.newpipe.util.ServiceSearchSupport

class RssSearchTest {
    private val service = ServiceList.Podcasts
    private val previousDownloader = NewPipe.getDownloader()
    private val previousLocalization = NewPipe.getPreferredLocalization()
    private val previousCountry = NewPipe.getPreferredContentCountry()
    private val requests = mutableListOf<Request>()
    private val inputs = mutableListOf<TrackedInput>()
    private var body = """{"resultCount":1,"results":[$SHOW]}"""
    private var status = 200
    private var finalUrl: String? = null
    private var headers: Map<String, List<String>> = emptyMap()
    private var captcha = false

    @Before
    fun setUp() {
        NewPipe.init(
            object : Downloader() {
                override fun execute(request: Request): Response = throw AssertionError("Search must use bounded streaming reads")

                override fun executeAsync(request: Request, callback: AsyncCallback) = throw AssertionError("Search does not use asynchronous downloader requests")

                override fun getStreaming(request: Request, timeoutMs: Long): StreamingResponse {
                    requests += request
                    assertEquals(RssSearchExtractor.REQUEST_TIMEOUT_MS, timeoutMs)
                    if (captcha) throw ReCaptchaException("fixture rate limit", request.url())
                    val input = TrackedInput(body).also(inputs::add)
                    return StreamingResponse(status, headers, input, finalUrl ?: request.url())
                }
            },
            previousLocalization,
            previousCountry
        )
    }

    @After
    fun tearDown() {
        NewPipe.init(previousDownloader, previousLocalization, previousCountry)
    }

    @Test
    fun globalShowSearchUsesOneKeylessRequestAndNativePodcastChannelIdentities() {
        assertTrue(ServiceSearchSupport.supportsSearch(service.serviceId))
        assertSame(service.searchQHFactory, ServiceSearchSupport.requireSearchFactory(service.serviceId))
        val result = SearchInfo.getInfo(service, service.searchQHFactory.fromQuery(QUERY))
        val show = result.relatedItems.single() as ChannelInfoItem
        assertEquals("Science & stories", show.name)
        assertEquals("Example author", show.description)
        assertEquals(RssLinks.channelUrl(FEED), show.url)
        assertEquals(service.serviceId, show.serviceId)
        assertSame(service, NewPipe.getServiceByUrl(show.url))
        assertEquals("https://images.example.org/show.jpg", show.thumbnailUrl)
        assertEquals(42L, show.streamCount)
        assertEquals(-1L, show.subscriberCount)
        assertNull(result.nextPage)
        assertTrue(result.errors.isEmpty())
        assertEquals(1, requests.size)
        val request = requests.single()
        assertEquals("https://api.podcastindex.org/search?term=science+%26+stories", request.url())
        assertEquals("GET", request.httpMethod())
        assertFalse(request.followRedirects())
        assertNull(request.dataToSend())
        assertNull(request.localization())
        assertEquals(setOf("Accept", "User-Agent"), request.headers().keys)
        assertEquals(listOf("application/json"), request.headers()["Accept"])
        assertTrue(request.headers().getValue("User-Agent").single().startsWith("WizeStream"))
        assertTrue(inputs.single().closed)
    }

    @Test
    fun searchFactoryEncodesUnicodeAndRejectsUnsupportedFiltersOrInvalidQueriesBeforeNetworking() {
        val factory = service.searchQHFactory
        val query = "café + قصص & science"
        val url = factory.fromQuery(query).url
        assertTrue(url.startsWith("https://api.podcastindex.org/search?term="))
        assertEquals(query, factory.getSearchString(url))
        for (invalid in listOf("", "   ", "a\nb", "a\u0000b", "a".repeat(RssSearchQueryHandlerFactory.MAX_QUERY_LENGTH + 1))) {
            assertThrows(ParsingException::class.java) { factory.fromQuery(invalid) }
        }
        assertThrows(ContentNotSupportedException::class.java) { factory.fromQuery(query, listOf(FilterItem(1, "episodes")), emptyList()) }
        assertThrows(ContentNotSupportedException::class.java) { factory.fromQuery(query, emptyList(), listOf(FilterItem(1, "date"))) }
        for (invalid in listOf(
            "https://evil.example/search?term=science",
            "http://api.podcastindex.org/search?term=science",
            "https://api.podcastindex.org:444/search?term=science",
            "https://name:secret@api.podcastindex.org/search?term=science",
            "$url&term=other",
            "$url#fragment",
            "$url&limit=100"
        )) {
            assertEquals("", factory.getSearchString(invalid))
        }
        assertTrue(requests.isEmpty())
    }

    @Test
    fun aRestoredHandlerCannotChooseAnotherOriginAndThereAreNoRemoteSuggestionsOrPages() {
        service.getSearchExtractor(SearchQueryHandler("https://evil.example", "https://evil.example", QUERY, emptyList(), emptyList())).fetchPage()
        assertTrue(requests.single().url().startsWith(RssSearchQueryHandlerFactory.ENDPOINT))
        assertNull(service.suggestionExtractor)
        assertThrows(ContentNotSupportedException::class.java) { service.getSearchExtractor(QUERY).getPage(Page("https://evil.example/page2")) }
        assertEquals(1, requests.size)
    }

    @Test
    fun canonicalDuplicateFeedsAndUnusableRowsDoNotReplaceTheFirstShow() {
        body = """{"results":[$SHOW,${SHOW.replace(FEED, "HTTPS://FEEDS.EXAMPLE.ORG:443/podcast.xml#directory").replace("Science & stories", "duplicate")},null,42,{"kind":"song","feedUrl":"$FEED"},{"kind":"podcast","feedUrl":"file:///private.xml","collectionName":"Local"}]}"""
        val result = search().initialPage
        assertEquals(listOf("Science & stories"), result.items.map { it.name })
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun optionalFieldsFallBackWithoutTrustingCredentialUrlsOrArtworkSchemes() {
        body = """{"results":[{"kind":"podcast","feedUrl":"$FEED","trackName":"Fallback name","trackCount":-2,"artworkUrl600":"file:///private.png","artworkUrl100":"https://user:secret@images.example.org/pic.jpg","artworkUrl60":"https://images.example.org/fallback.jpg"}]}"""
        val show = search().initialPage.items.single() as ChannelInfoItem
        assertEquals("Fallback name", show.name)
        assertEquals("", show.description)
        assertEquals(-1L, show.streamCount)
        assertEquals("https://images.example.org/fallback.jpg", show.thumbnailUrl)
        body = """{"results":[${SHOW.replace(FEED, "https://user:secret@feeds.example.org/podcast.xml")}]}"""
        assertThrows(ParsingException::class.java) { search() }
    }

    @Test
    fun anEmptyResultsArrayIsDistinctFromMalformedOrWhollyUnusableData() {
        body = """{"resultCount":0,"results":[]}"""
        assertTrue(search().initialPage.items.isEmpty())
        for (invalid in listOf("{}", "<html>unavailable</html>", "{\"results\":{}}", "{\"results\":[null,42,{}]}")) {
            body = invalid
            assertThrows(ParsingException::class.java) { search() }
        }
        assertTrue(inputs.all { it.closed })
    }

    @Test
    fun directoryHttpErrorsAndRateLimitsDoNotBecomeEmptySearchesOrWebsiteFallbacks() {
        for (code in listOf(301, 401, 403, 500)) {
            status = code
            assertThrows(ExtractionException::class.java) { search() }
            assertEquals(0, inputs.last().consumed)
        }
        status = 429
        assertThrows(ServiceTemporaryBlockedException::class.java) { search() }
        captcha = true
        assertThrows(ServiceTemporaryBlockedException::class.java) { search() }
        assertEquals(6, requests.size)
        assertTrue(inputs.all { it.closed })
    }

    @Test
    fun redirectsReportedByCompatibilityDownloadersAreRejectedBeforeBodyReads() {
        finalUrl = "https://evil.example/search?term=science"
        assertThrows(ParsingException::class.java) { search() }
        assertEquals(0, inputs.single().consumed)
        assertTrue(inputs.single().closed)
    }

    @Test
    fun oversizedContentLengthIsRejectedWithoutConsumingTheBody() {
        headers = mapOf("Content-Length" to listOf((RssSearchExtractor.MAX_RESPONSE_BYTES + 1).toString()))
        assertThrows(ParsingException::class.java) { search() }
        assertEquals(0, inputs.single().consumed)
        assertTrue(inputs.single().closed)
    }

    @Test
    fun missingOrFalseContentLengthCannotBypassTheStreamingByteBound() {
        headers = mapOf("Content-Length" to listOf("1"))
        body = " ".repeat(RssSearchExtractor.MAX_RESPONSE_BYTES + 16_384)
        assertThrows(ParsingException::class.java) { search() }
        assertEquals(RssSearchExtractor.MAX_RESPONSE_BYTES + 1, inputs.single().consumed)
        assertTrue(inputs.single().closed)
    }

    @Test
    fun oversizedResultListsFailWithoutPresentingASilentlyTruncatedCatalog() {
        body = "{\"results\":[${List(RssSearchExtractor.MAX_RESULTS + 1) { "{}" }.joinToString(",")}] }"
        assertThrows(ParsingException::class.java) { search() }
        assertTrue(inputs.single().closed)
    }

    @Test
    fun interruptedSearchClosesTheResponseWithoutParsingOrReturningPartialData() {
        try {
            Thread.currentThread().interrupt()
            assertThrows(InterruptedIOException::class.java) { search() }
        } finally {
            Thread.interrupted()
        }
        assertEquals(0, inputs.single().consumed)
        assertTrue(inputs.single().closed)
    }

    private fun search() = service.getSearchExtractor(QUERY).apply { fetchPage() }

    private class TrackedInput(body: String) : ByteArrayInputStream(body.toByteArray(Charsets.UTF_8)) {
        var closed = false
        val consumed get() = pos
        override fun close() {
            closed = true
        }
    }

    companion object {
        private const val QUERY = "science & stories"
        private const val FEED = "https://feeds.example.org/podcast.xml"
        private const val SHOW = """{"kind":"podcast","collectionId":123,"collectionName":"Science & stories","artistName":"Example author","feedUrl":"https://feeds.example.org/podcast.xml","artworkUrl600":"https://images.example.org/show.jpg","trackCount":42}"""
    }
}
