/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.bilibili.extractors

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException

class BilibiliDashFieldsTest {
    @Test
    fun acceptsCamelAndSnakeCaseTrackMetadata() {
        val camel = JsonParser.`object`().from(
            """{"baseUrl":"https://example.com/a.m4s","backupUrl":["https://example.com/b.m4s"],"SegmentBase":{"Initialization":"0-99","indexRange":"100-199"},"frameRate":"30"}"""
        )
        val snake = JsonParser.`object`().from(
            """{"base_url":"https://example.com/a.m4s","backup_url":["https://example.com/b.m4s"],"segment_base":{"initialization":"0-99","index_range":"100-199"},"frame_rate":"30"}"""
        )
        for (track in listOf(camel, snake)) {
            assertEquals("https://example.com/a.m4s", BilibiliDashFields.mediaUrl(track))
            assertEquals("https://example.com/b.m4s", BilibiliDashFields.backupUrls(track).getString(0))
            val segment = BilibiliDashFields.segmentBase(track)
            assertEquals("0-99", BilibiliDashFields.initialization(segment))
            assertEquals("100-199", BilibiliDashFields.indexRange(segment))
            assertEquals("30", BilibiliDashFields.frameRate(track))
        }
    }

    @Test
    fun usesNonblankAliasWhenPrimaryIsEmpty() {
        val track = JsonParser.`object`().from("""{"baseUrl":"","base_url":"https://example.com/media"}""")
        assertEquals("https://example.com/media", BilibiliDashFields.mediaUrl(track))
    }

    @Test(expected = ParsingException::class)
    fun missingMediaUrlIsAnExtractionError() {
        BilibiliDashFields.mediaUrl(JsonParser.`object`().from("{}"))
    }
}
