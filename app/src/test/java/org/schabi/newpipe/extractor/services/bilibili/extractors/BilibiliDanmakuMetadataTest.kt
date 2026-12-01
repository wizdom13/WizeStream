package org.schabi.newpipe.extractor.services.bilibili.extractors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.services.bilibili.WatchDataCache

class BilibiliDanmakuMetadataTest {
    private val requests = mutableListOf<Request>()
    private val downloader = object : Downloader() {
        override fun executeAsync(request: Request, callback: AsyncCallback) = throw AssertionError("Unexpected asynchronous extraction")

        override fun execute(request: Request): Response {
            requests += request
            val body = """{"code":0,"data":{"pages":[{"cid":11},{"cid":22}]}}"""
            return Response(200, "OK", emptyMap(), body, body.toByteArray(), request.url())
        }
    }

    @Test
    fun reloadsTheSelectedPartsCidAfterAnEmptyWatchCache() {
        val cache = WatchDataCache()
        val id = "BV17x411w7KC?p=2"
        val cid = BilibiliDanmakuMetadata.contentId(cache, id, "https://www.bilibili.com/video/" + id, downloader)
        assertEquals(22L, cid)
        assertEquals(22L, cache.getCid(id))
        assertEquals("https://api.bilibili.com/x/web-interface/wbi/view?bvid=BV17x411w7KC", requests.single().url())
        assertEquals(listOf(""), requests.single().headers()["Cookie"])
    }

    @Test
    fun usesExistingMetadataWithoutAnotherNetworkRequest() {
        val cache = WatchDataCache().apply { setCid("episode", 55) }
        assertEquals(55L, BilibiliDanmakuMetadata.contentId(cache, "episode", "https://www.bilibili.com/bangumi/play/ep55", downloader))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun unavailablePartIsNotReplacedWithTheFirstPartsComments() {
        val cache = WatchDataCache()
        assertThrows(ParsingException::class.java) {
            BilibiliDanmakuMetadata.contentId(cache, "part3", "https://www.bilibili.com/video/BV17x411w7KC?p=3", downloader)
        }
    }
}
