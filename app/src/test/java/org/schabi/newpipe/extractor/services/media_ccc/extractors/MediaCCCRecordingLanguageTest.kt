// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.extractor.services.media_ccc.extractors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType

class MediaCCCRecordingLanguageTest {
    private fun audio(language: String?): AudioStream {
        val builder = AudioStream.Builder()
            .setId("recording")
            .setContent("https://example.org/sample", true)
            .setAverageBitrate(128)
            .setMediaFormat(MediaFormat.MP3)
        MediaCCCStreamExtractor.applyLanguage(builder, language, "eng")
        return builder.build()
    }

    @Test
    fun groupsFormatsByLanguageAndIdentifiesOriginal() {
        val english = audio("eng")
        assertEquals("en", english.audioLocale)
        assertEquals(english.audioTrackId, audio("en").audioTrackId)
        assertEquals(AudioTrackType.ORIGINAL, english.audioTrackType)
        assertEquals("de", audio("deu").audioLocale)
        assertEquals(AudioTrackType.DUBBED, audio("deu").audioTrackType)
        assertNull(audio(null).audioTrackId)
        assertNull(audio("eng-deu-spa").audioTrackId)
    }
}
