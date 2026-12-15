/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.bilibili.extractors

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException

class BilibiliAudioCandidatesTest {
    private val audio = """{"codecs":"mp4a.40.2","base_url":"https://example.org/a","segment_base":{"initialization":"0-99","index_range":"100-200"}}"""

    @Test
    fun badOptionalAndPrimaryRowsDoNotHideAValidTrackOrMutateTheResponse() {
        val malformed = audio.replace("100-200", "200-100")
        val response = JsonParser.`object`().from(
            """{"audio":[$malformed,$audio],"flac":{"audio":$malformed},"dolby":{"audio":[{"id":1}]}}"""
        )
        for (optional in listOf(true, true, false)) {
            val track = BilibiliDashFields.audioTracks(response, optional).single()
            assertEquals("https://example.org/a", BilibiliDashFields.mediaUrl(track))
        }
        assertEquals(2, response.getArray("audio").size)
    }

    @Test
    fun missingPrimaryPromotesOneUsableBackupWithoutRepeatingIt() {
        val track = JsonParser.`object`().from(
            """{"backupUrl":[null,"","invalid","https://example.org/a"],"backup_url":["https://example.org/a","https://example.org/b"]}"""
        )
        assertEquals("https://example.org/a", BilibiliDashFields.mediaUrl(track))
        assertEquals(listOf("https://example.org/b"), BilibiliDashFields.backupUrls(track).toList())
    }

    @Test(expected = ParsingException::class)
    fun whollyInvalidPrimaryAudioRemainsAnExtractionFailure() {
        val response = JsonParser.`object`().from("""{"audio":[{"codecs":"mp4a"}]}""")
        BilibiliDashFields.audioTracks(response, false)
    }
}
