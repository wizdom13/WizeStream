package org.schabi.newpipe.extractor.services.bilibili.extractors

import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.bulletComments.BulletCommentsInfo
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.bilibili.WatchDataCache

class BilibiliDanmakuExtractorTest {
    @Test
    fun ordinaryExtractionLoadsUncompressedCommentsWithoutPriorStreamExtraction() {
        val previousDownloader = NewPipe.getDownloader()
        val previousLocalization = NewPipe.getPreferredLocalization()
        val previousCountry = NewPipe.getPreferredContentCountry()
        val requests = mutableListOf<String>()
        val downloader = object : Downloader() {
            override fun executeAsync(request: Request, callback: AsyncCallback) = throw AssertionError("Unexpected asynchronous extraction")

            override fun execute(request: Request): Response {
                requests += request.url()
                val body = when {
                    request.url().contains("/wbi/view?") -> """{"code":0,"data":{"pages":[{"cid":11},{"cid":22}]}}"""
                    request.url().endsWith("oid=22") -> """<i><d p="broken">bad</d><d p="1.234,1,25,16777215,0,0,user,1">first</d><d p="2,5,25,255,0,0,user,2">second</d></i>"""
                    else -> error("Unexpected network request: " + request.url())
                }
                return Response(200, "OK", emptyMap(), body, body.toByteArray(), request.url())
            }
        }
        try {
            NewPipe.init(downloader, Localization.DEFAULT, ContentCountry.DEFAULT)
            val service = ServiceList.BiliBili
            val extractor = BilibiliBulletCommentsExtractor(
                service,
                service.bulletCommentsLHFactory.fromUrl("https://www.bilibili.com/video/BV17x411w7KC?p=2"),
                WatchDataCache()
            )
            val info = BulletCommentsInfo.getInfo(extractor)
            assertEquals(listOf("first", "second"), info.relatedItems.map { it.commentText })
            assertEquals(listOf(1234L, 2000L), info.relatedItems.map { it.duration.toMillis() })
            assertEquals(2, requests.size)
            // Cleanup also works for ordinary videos, which never own a websocket.
            extractor.disconnect()
        } finally {
            NewPipe.init(previousDownloader, previousLocalization, previousCountry)
        }
    }
}
