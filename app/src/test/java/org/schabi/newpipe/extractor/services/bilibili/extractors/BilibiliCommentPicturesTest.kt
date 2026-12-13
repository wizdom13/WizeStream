package org.schabi.newpipe.extractor.services.bilibili.extractors

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.comments.CommentPictures

class BilibiliCommentPicturesTest {
    @Test
    fun extractsHttpAndProtocolRelativePicturesAsTheSameHttpsUrlsUsedByTheViewer() {
        val content = JsonParser.`object`().from(
            """{"pictures":[{"img_src":"http://i0.hdslb.com/bfs/new_dyn/a.png","img_width":640,"img_height":480},{"img_src":"//i1.hdslb.com/bfs/new_dyn/b.png","img_width":100,"img_height":200}]}"""
        )
        val pictures = BilibiliCommentPictures.parse(content)
        assertEquals(listOf("https://i0.hdslb.com/bfs/new_dyn/a.png", "https://i1.hdslb.com/bfs/new_dyn/b.png"), pictures.map(Image::getUrl))
        assertEquals(480, pictures[0].height)
        assertEquals(pictures.map(Image::getUrl), CommentPictures.displayable(pictures).map(Image::getUrl))
    }

    @Test
    fun viewerUrlPreservesExtractedPicturePathAndQueryForBrowser() {
        val content = JsonParser.`object`().from(
            """{"pictures":[{"img_src":"//i0.hdslb.com/bfs/new_dyn/a.png?size=original"}]}"""
        )
        val url = CommentPictures.displayable(BilibiliCommentPictures.parse(content)).single().url
        assertEquals("https://i0.hdslb.com/bfs/new_dyn/a.png?size=original", url)
        assertEquals(url, CommentPictures.normalizeUrl(url))
    }

    @Test
    fun malformedEntriesAndDuplicatesDoNotHideValidPictures() {
        val content = JsonParser.`object`().from(
            """{"pictures":[null,5,{},{"img_src":"file:///private"},{"img_src":"https://i0.hdslb.com/p.png"},{"img_src":"http://i0.hdslb.com/p.png"}]}"""
        )
        assertEquals(listOf("https://i0.hdslb.com/p.png"), BilibiliCommentPictures.parse(content).map(Image::getUrl))
    }

    @Test
    fun appliesTheSameBoundedHttpsPolicyToInlineAndFullSizeViews() {
        val values = (1..12).map { Image("https://example.com/" + it, -1, -1, Image.ResolutionLevel.UNKNOWN) }
        assertEquals(10, CommentPictures.displayable(values).size)
        val invalid = listOf("http://example.com/plain", "http://hdslb.com.evil.example/a", "https://user:password@example.com/a")
            .map { Image(it, -1, -1, Image.ResolutionLevel.UNKNOWN) }
        assertTrue(CommentPictures.displayable(invalid).isEmpty())
    }
}
