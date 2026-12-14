/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.peertube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.plugin.TagCombination
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagQueryContext

class PeertubeTagProviderTest {
    private val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)

    @Test
    fun exactNativeTagParametersAreEncodedAndDoNotSubstituteKeywordSearch() {
        val request = TagContentRequest(context, listOf("space & time", "علوم"), TagCombination.ALL, emptyList(), emptyMap())
        val url = PeertubeTagProvider.requestUrl("https://example.invalid", request, 100)
        assertTrue(url.startsWith("https://example.invalid/api/v1/videos?start=100&count=100"))
        assertTrue(url.contains("tagsAllOf=space+%26+time"))
        assertTrue(url.contains("tagsAllOf=%D8%B9%D9%84%D9%88%D9%85"))
        assertTrue(url.contains("privacyOneOf=1&nsfw=false"))
        assertFalse(url.contains("search="))
    }

    @Test
    fun instanceChangeRetiresProviderBeforeAnotherRequest() {
        val service = PeertubeService(3, PeertubeInstance("https://first.example.invalid"))
        val requests = mutableListOf<String>()
        val request = TagContentRequest(context, listOf("physics"), TagCombination.ALL, emptyList(), emptyMap())
        val provider = PeertubeTagProvider(service) { url ->
            requests.add(url)
            """{"total":0,"data":[]}"""
        }
        assertNull(provider.getTagContent(request, null).nextCursor)
        service.setInstance(PeertubeInstance("https://second.example.invalid"))
        assertThrows(IllegalStateException::class.java) { provider.getTagCapabilities(context) }
        assertThrows(IllegalStateException::class.java) { provider.getTagContent(request, null) }
        assertEquals(1, requests.size)

        val replacement = PeertubeTagProvider(service) { url ->
            requests.add(url)
            """{"total":0,"data":[]}"""
        }
        assertNull(replacement.getTagContent(request, null).nextCursor)
        assertTrue(requests.last().startsWith("https://second.example.invalid/"))
    }

    @Test
    fun instanceChangeDuringFetchDiscardsReturnedPage() {
        val service = PeertubeService(3, PeertubeInstance("https://first.example.invalid"))
        val request = TagContentRequest(context, listOf("physics"), TagCombination.ALL, emptyList(), emptyMap())
        val provider = PeertubeTagProvider(service) {
            service.setInstance(PeertubeInstance("https://second.example.invalid"))
            """{"total":0,"data":[]}"""
        }
        assertThrows(IllegalStateException::class.java) { provider.getTagContent(request, null) }
    }

    @Test(expected = IllegalArgumentException::class)
    fun unsupportedExclusionFailsClosed() {
        PeertubeTagProvider.requestUrl(
            "https://example.invalid",
            TagContentRequest(
                context,
                listOf("physics"),
                TagCombination.ANY,
                listOf("music"),
                emptyMap()
            ),
            0
        )
    }
}
