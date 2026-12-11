/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.peertube

import org.junit.Assert.assertFalse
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
