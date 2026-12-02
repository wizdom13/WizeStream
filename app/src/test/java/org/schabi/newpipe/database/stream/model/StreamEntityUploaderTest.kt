/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.database.stream.model

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemExtractor
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector
import org.schabi.newpipe.extractor.stream.StreamType

class StreamEntityUploaderTest {
    @Test
    fun playlistEntriesWithoutUploaderMetadataRetainTheirIdentityAndOrder() {
        val collector = StreamInfoItemsCollector(SERVICE_ID)
        collector.commit(playlistItem("missing0001", "Lesson without byline", null))
        collector.commit(playlistItem("known000001", "Lesson with byline", "Teacher"))

        val items = collector.items
        assertEquals(2, items.size)
        assertNull(items[0].uploaderName)
        assertEquals("Teacher", items[1].uploaderName)
        assertTrue(collector.errors.any { it.message == "Could not get uploader name" })

        val stored = items.map(::StreamEntity)

        assertEquals(items.map { it.url }, stored.map { it.url })
        assertEquals(listOf("Lesson without byline", "Lesson with byline"), stored.map { it.title })
        assertEquals(listOf("", "Teacher"), stored.map { it.uploader })
        assertEquals(listOf(62L, 62L), stored.map { it.duration })
        assertTrue(stored.all { it.serviceId == SERVICE_ID && it.streamType == StreamType.VIDEO_STREAM })
    }

    @Test
    fun fullStreamInfoWithNullUploaderCanBeStored() {
        val info = streamInfo().apply { uploaderName = null }

        val stored = StreamEntity(info)

        assertEquals("", stored.uploader)
        assertEquals(info.serviceId, stored.serviceId)
        assertEquals(info.url, stored.url)
        assertEquals(info.name, stored.title)
        assertEquals(info.streamType, stored.streamType)
        assertEquals(info.duration, stored.duration)
    }

    @Test
    fun fullStreamInfoKeepsAKnownUploader() {
        val info = streamInfo().apply {
            uploaderName = "Course creator"
            uploaderUrl = "https://www.youtube.com/channel/UC1234567890123456789012"
        }

        val stored = StreamEntity(info)

        assertEquals(info.uploaderName, stored.uploader)
        assertEquals(info.uploaderUrl, stored.uploaderUrl)
    }

    private fun playlistItem(id: String, title: String, uploader: String?): YoutubeStreamInfoItemExtractor {
        val renderer = JsonParser.`object`().from(
            """
            {
              "videoId": "$id",
              "title": {"simpleText": "$title"},
              "lengthText": {"simpleText": "1:02"}
            }
            """.trimIndent()
        )
        if (uploader != null) {
            renderer["shortBylineText"] = JsonObject().apply { this["simpleText"] = uploader }
        }
        return YoutubeStreamInfoItemExtractor(renderer, null)
    }

    private fun streamInfo() = StreamInfo(
        SERVICE_ID,
        "https://www.youtube.com/watch?v=fullinfo001",
        "https://www.youtube.com/watch?v=fullinfo001",
        StreamType.VIDEO_STREAM,
        "fullinfo001",
        "Full lesson",
        0
    ).apply { duration = 120 }

    companion object {
        private const val SERVICE_ID = 0
    }
}
