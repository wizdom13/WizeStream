package org.schabi.newpipe.extractor.services.bilibili.extractors

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException

class BilibiliDanmakuPayloadTest {
    private val xml = """<?xml version="1.0" encoding="UTF-8"?><i><state>0</state><d p="1.234,1,25,16777215,0,0,user,1">Hello 世界</d></i>"""

    @Test
    fun acceptsPlainHttpDecodedXmlAndAllAdvertisedCompressionForms() {
        val bytes = xml.toByteArray()
        val gzip = ByteArrayOutputStream().apply { GZIPOutputStream(this).use { it.write(bytes) } }.toByteArray()
        val variants = listOf(bytes, ("\uFEFF  " + xml).toByteArray(), deflate(bytes, true), deflate(bytes, false), gzip)
        variants.forEach { payload ->
            val comment = BilibiliDanmakuPayload.parse(payload).selectFirst("d")!!
            assertEquals("Hello 世界", comment.text())
            assertTrue(BilibiliDanmakuPayload.isRenderable(comment))
            assertEquals(1234L, BilibiliBulletCommentsInfoItemExtractor(comment).duration.toMillis())
        }
    }

    @Test(timeout = 2_000)
    fun truncatedEmptyAndNonXmlResponsesFailWithoutBlockingExtraction() {
        val compressed = deflate(xml.toByteArray(), true)
        listOf(byteArrayOf(), compressed.copyOf(4), "<html>blocked</html>".toByteArray(), byteArrayOf(0, 1, 2)).forEach { payload ->
            assertThrows(ParsingException::class.java) { BilibiliDanmakuPayload.parse(payload) }
        }
    }

    @Test(timeout = 5_000)
    fun rejectsAnInflatedResponseOverTheBound() {
        val huge = ("<i>" + " ".repeat(8 * 1024 * 1024) + "</i>").toByteArray()
        assertThrows(ParsingException::class.java) { BilibiliDanmakuPayload.parse(deflate(huge, true)) }
    }

    @Test
    fun malformedAndVotingItemsCannotDiscardValidComments() {
        val body = """<i><d p="broken">bad</d><d p="1,1,25,16777215,0,3,user,2">vote</d><d p="2.500,5,25,255,0,0,user,3">valid</d></i>"""
        val comments = BilibiliDanmakuPayload.parse(body.toByteArray()).select("d")
        assertFalse(BilibiliDanmakuPayload.isRenderable(comments[0]))
        assertFalse(BilibiliDanmakuPayload.isRenderable(comments[1]))
        assertTrue(BilibiliDanmakuPayload.isRenderable(comments[2]))
        assertEquals(2500L, BilibiliBulletCommentsInfoItemExtractor(comments[2]).duration.toMillis())
    }

    @Test(timeout = 1_000)
    fun retainsExactSourceTimeWithoutTheLegacyDisplayDelay() {
        assertEquals(0L, BilibiliDanmakuPayload.duration("0").toMillis())
        assertEquals(1999L, BilibiliDanmakuPayload.duration("1.9999").toMillis())
        listOf("-1", "NaN", "Infinity", "1e100000000", "1e-100000000", ".", "999999999999999999999999999999").forEach { time ->
            assertThrows(ParsingException::class.java) { BilibiliDanmakuPayload.duration(time) }
        }
    }

    private fun deflate(data: ByteArray, raw: Boolean): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, raw)
        return try {
            ByteArrayOutputStream().apply {
                DeflaterOutputStream(this, deflater).use { it.write(data) }
            }.toByteArray()
        } finally {
            deflater.end()
        }
    }
}
