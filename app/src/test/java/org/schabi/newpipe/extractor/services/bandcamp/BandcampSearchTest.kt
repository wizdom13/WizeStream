package org.schabi.newpipe.extractor.services.bandcamp

import com.grack.nanojson.JsonParser
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.services.bandcamp.extractors.BandcampExtractorHelper
import org.schabi.newpipe.extractor.services.bandcamp.linkHandler.BandcampChannelTabHandler

class BandcampSearchTest {
    private val oldDownloader = NewPipe.getDownloader()
    private val oldLocalization = NewPipe.getPreferredLocalization()
    private val oldCountry = NewPipe.getPreferredContentCountry()
    private val requests = mutableListOf<Request>()
    private var response = ""
    private val releaseResponses = mutableMapOf<String, Pair<Int, String>>()

    @Before
    fun setUp() {
        NewPipe.init(object : Downloader() {
            override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall = throw UnsupportedOperationException()

            override fun execute(request: Request): Response {
                requests += request
                val (code, body) = releaseResponses.entries.firstOrNull { request.url().contains(it.key) }?.value ?: (200 to response)
                return Response(code, "Fixture", emptyMap(), body, body.toByteArray(), request.url())
            }
        })
    }

    @After
    fun tearDown() {
        NewPipe.init(oldDownloader, oldLocalization, oldCountry)
    }

    private fun releases(type: String, ids: List<Int>, embedded: String = ""): BandcampChannelTabHandler {
        val rows = ids.joinToString(",") {
            """{"item_type":"$type","item_id":$it,"band_id":1,"band_name":"Fixture","title":"Item $it","art_id":3,"bandcamp_url":"$embedded"}"""
        }
        val tab = if (type == "album") ChannelTabs.ALBUMS else ChannelTabs.TRACKS
        return BandcampChannelTabHandler("https://fixture.bandcamp.com", "1", tab, JsonParser.array().from("[$rows]"))
    }

    @Test
    fun pagedArtistTabsResolveDistinctIdsOnceAndContinueOnFreshExtractors() {
        for (type in listOf("track", "album")) {
            requests.clear()
            val handler = releases(type, (1..12).toList() + 1 + 13)
            response = """{"bandcamp_url":"https://fixture.bandcamp.com/$type/fixture"}"""
            val extractor = ServiceList.Bandcamp.getChannelTabExtractor(handler)
            extractor.fetchPage()
            val first = extractor.initialPage
            assertEquals((1..12).map { "Item $it" }, first.items.map { it.name })
            assertTrue(extractor.initialPage.hasNextPage())
            assertEquals(12, requests.size)
            val second = ServiceList.Bandcamp.getChannelTabExtractor(handler).getPage(first.nextPage)
            assertEquals("Item 13", second.items.single().name)
            assertFalse(second.hasNextPage())
            assertEquals(13, requests.size)
            assertThrows(ParsingException::class.java) { extractor.getPage(Page("bad", "$type:1")) }
        }
    }

    @Test
    fun onlyCanonicalMatchingReleaseLinksSkipResolution() {
        response = """{"bandcamp_url":"https://fixture.bandcamp.com/track/resolved"}"""
        fun url(link: String): String {
            val extractor = ServiceList.Bandcamp.getChannelTabExtractor(releases("track", listOf(1), link))
            extractor.fetchPage()
            return extractor.initialPage.items.single().url
        }
        assertEquals("https://fixture.bandcamp.com/track/test", url("http://fixture.bandcamp.com/track/test?ref=tab"))
        assertTrue(requests.isEmpty())
        for (other in listOf("https://example.org/track/test", "https://fixture.bandcamp.com/album/test", "/track/test")) {
            assertEquals("https://fixture.bandcamp.com/track/resolved", url(other))
        }
        assertEquals(3, requests.size)
    }

    @Test
    fun throttlingStopsFurtherLookupsAndAllowsARetryWithoutLosingSuccessfulItems() {
        response = """{"bandcamp_url":"https://fixture.bandcamp.com/track/test"}"""
        releaseResponses["tralbum_id=2&"] = 429 to ""
        val extractor = ServiceList.Bandcamp.getChannelTabExtractor(releases("track", (1..15).toList()))
        extractor.fetchPage()
        val partial = extractor.initialPage
        assertEquals(2, requests.size)
        assertEquals("Item 1", partial.items.single().name)
        assertTrue(partial.errors.single().message.orEmpty().contains("429"))
        assertFalse(partial.hasNextPage())
        releaseResponses.clear()
        assertEquals(12, extractor.initialPage.items.size)
        assertEquals(13, requests.size)
    }

    @Test
    fun initialSearchAndPaginationSendCompatibilityCookieAndExtractResults() {
        response = """
            <ul><li class="searchresult">
              <div class="art"><img src="https://example.com/art.jpg"></div>
              <div class="result-info"><div class="itemtype">ARTIST</div>
                <div class="heading">Fixture artist</div>
                <div class="itemurl">https://fixture.bandcamp.com</div>
                <div class="subhead">Music</div>
              </div>
            </li></ul>
            <ul class="pagelist"><li><span>1</span></li><li><a>2</a></li></ul>
        """.trimIndent()
        val extractor = ServiceList.Bandcamp.getSearchExtractor("fixture")
        extractor.fetchPage()
        val first = extractor.initialPage
        assertEquals("Fixture artist", first.items.single().name)
        assertTrue(first.errors.isEmpty())
        val next = first.nextPage
        assertTrue(next.url.endsWith("page=2"))
        assertEquals("Fixture artist", extractor.getPage(Page(next.url)).items.single().name)
        assertEquals(2, requests.size)
        for (request in requests) {
            assertEquals("GET", request.httpMethod())
            assertEquals(listOf("identity"), request.headers()["Cookie"])
        }
    }

    @Test
    fun suggestionsUseJsonPostAndPreserveUnicodeAndQuotes() {
        response = """{"auto":{"results":[{"name":"Artist"},{"name":"Album"},{"name":"Artist"}]}}"""
        val query = "quoted \"music\"\nالعربية"
        assertEquals(listOf("Artist", "Album"), ServiceList.Bandcamp.suggestionExtractor.suggestionList(query))
        val request = requests.single()
        assertEquals("POST", request.httpMethod())
        assertEquals("https://bandcamp.com/api/bcsearch_public_api/1/autocomplete_elastic", request.url())
        assertEquals(listOf("application/json"), request.headers()["Content-Type"])
        assertFalse(request.headers().containsKey("Cookie"))
        val body = JsonParser.`object`().from(String(request.dataToSend()!!, Charsets.UTF_8))
        assertEquals(query, body.getString("search_text"))
        assertTrue(body.containsKey("fan_id"))
        assertEquals(null, body["fan_id"])
        assertFalse(body.getBoolean("full_page"))
        assertEquals("", body.getString("search_filter"))
    }

    @Test
    fun malformedOrEmptySuggestionsReturnAnEmptyList() {
        for (body in listOf("not JSON", "{}", "{\"auto\":{\"results\":[]}}")) {
            response = body
            assertTrue(ServiceList.Bandcamp.suggestionExtractor.suggestionList("fixture").isEmpty())
        }
    }

    @Test
    fun missingBandcampItemUrlIsReportedAsParsingError() {
        response = "{}"

        val error = assertThrows(ParsingException::class.java) {
            BandcampExtractorHelper.getStreamUrlFromIds(1, 2, "a")
        }

        assertEquals("Bandcamp response did not contain an album or track URL", error.message)
        assertTrue(requests.single().url().contains("/api/mobile/22/tralbum_details"))
    }

    @Test
    fun legacyReleaseHtmlFallsBackOnceToNewerMobileEndpoint() {
        releaseResponses["/mobile/22/"] = 200 to "<html>Unexpected page</html>"
        releaseResponses["/mobile/25/"] = 200 to """{"bandcamp_url":"http://fixture.bandcamp.com/track/fixture"}"""

        assertEquals(
            "https://fixture.bandcamp.com/track/fixture",
            BandcampExtractorHelper.getStreamUrlFromIds(1, 2, "track")
        )
        assertEquals(2, requests.size)
        assertTrue(requests[0].url().contains("/mobile/22/"))
        assertTrue(requests[1].url().contains("/mobile/25/"))
        assertTrue(requests.all { it.url().endsWith("band_id=1&tralbum_id=2&tralbum_type=t") })
    }

    @Test
    fun rateLimitedReleaseDoesNotRetryAnotherEndpoint() {
        releaseResponses["/mobile/22/"] = 429 to "<html>Too many requests</html>"
        val error = assertThrows(ParsingException::class.java) {
            BandcampExtractorHelper.getStreamUrlFromIds(1, 2, "track")
        }
        assertEquals("Bandcamp release details returned HTTP 429", error.message)
        assertEquals(1, requests.size)
    }

    @Test
    fun artistTabReusesCapturedDiscographyWithoutAnotherBandDetailsRequest() {
        val discography = JsonParser.array().from(
            """[{"item_type":"track","item_id":2,"band_id":1,"band_name":"Fixture","title":"Fixture track","art_id":3}]"""
        )
        val handler = BandcampChannelTabHandler(
            "https://fixture.bandcamp.com",
            "1",
            ChannelTabs.TRACKS,
            discography
        )
        response = """{"bandcamp_url":"https://fixture.bandcamp.com/track/fixture"}"""
        val extractor = ServiceList.Bandcamp.getChannelTabExtractor(handler)
        extractor.fetchPage()
        val page = extractor.initialPage
        assertEquals("Fixture track", page.items.single().name)
        assertTrue(page.errors.isEmpty())
        assertEquals(1, requests.size)
        assertTrue(requests.single().url().contains("/tralbum_details"))
    }

    @Test
    fun albumRowsUseEmbeddedOrAlbumArtWithoutFetchingIndividualTracks() {
        for (count in listOf(1, 5, 9, 10, 30)) {
            requests.clear()
            val tracks = (1..count).joinToString(",") {
                val art = if (it == 1) "77" else "null"
                """{"title":"Test $it","title_link":"track/test-$it","duration":100,"art_id":$art}"""
            }
            response = albumPage(tracks, "42")
            val extractor = ServiceList.Bandcamp.getPlaylistExtractor("https://fixture.bandcamp.com/album/test")
            extractor.fetchPage()
            val page = extractor.initialPage
            assertTrue(page.errors.isEmpty())
            assertEquals(count, page.items.size)
            assertEquals(BandcampExtractorHelper.getImageUrl(77, true), page.items.first().thumbnailUrl)
            page.items.drop(1).forEach { assertEquals(BandcampExtractorHelper.getImageUrl(42, true), it.thumbnailUrl) }
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun missingAlbumArtDoesNotTriggerANetworkFallback() {
        response = albumPage("""{"title":"Test","title_link":"track/test","duration":100}""", "null")
        val extractor = ServiceList.Bandcamp.getPlaylistExtractor("https://fixture.bandcamp.com/album/test")
        extractor.fetchPage()
        assertTrue(extractor.initialPage.items.single().thumbnailUrl.isNullOrEmpty())
        assertEquals(1, requests.size)
    }

    private fun albumPage(tracks: String, artId: String): String {
        val data = """{"art_id":$artId,"trackinfo":[$tracks]}""".replace('"'.toString(), "&quot;")
        return """<html><script data-tralbum="$data" data-embed="{&quot;album_title&quot;:&quot;Test&quot;}"></script></html>"""
    }
}
