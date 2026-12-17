package org.schabi.newpipe.extractor.services.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.localization.Localization

class YoutubeChannelHandleFallbackTest {
    @Test
    fun resolvesChannelIdFromHandlePageAfterApi404() {
        val channelId = "UC1234567890abcdefghijkl"
        val downloader = HtmlDownloader(
            """<link rel="canonical" href="https://www.youtube.com/channel/$channelId">"""
        )

        assertEquals(
            channelId,
            YoutubeChannelHandleFallback.resolve(
                downloader,
                "@LaPsychiatrieduSoleil",
                Localization.DEFAULT
            )
        )
        assertEquals(
            "https://www.youtube.com/@LaPsychiatrieduSoleil",
            downloader.requestedUrl
        )
        assertTrue(downloader.sentConsentCookie)
    }

    @Test
    fun resolvesChannelIdFromEmbeddedMetadata() {
        val channelId = "UCabcdefghijkl1234567890"
        val page = """<script>{"externalId":"$channelId"}</script>"""

        assertEquals(channelId, YoutubeChannelHandleFallback.extractChannelId(page))
    }

    @Test
    fun ignoresNonHandlePathsAndUnrelatedPages() {
        val downloader = HtmlDownloader("<html></html>")

        assertNull(
            YoutubeChannelHandleFallback.resolve(
                downloader,
                "channel/UC1234567890abcdefghijkl",
                Localization.DEFAULT
            )
        )
        assertNull(YoutubeChannelHandleFallback.extractChannelId("<html></html>"))
        assertNull(downloader.requestedUrl)
    }

    private class HtmlDownloader(private val page: String) : Downloader() {
        var requestedUrl: String? = null
        var sentConsentCookie = false

        override fun execute(request: Request): Response {
            requestedUrl = request.url()
            sentConsentCookie = request.headers()["Cookie"]?.isNotEmpty() == true
            return Response(
                200,
                "OK",
                emptyMap(),
                page,
                page.toByteArray(),
                request.url()
            )
        }

        override fun executeAsync(
            request: Request,
            callback: AsyncCallback
        ): CancellableCall = throw UnsupportedOperationException()
    }
}
