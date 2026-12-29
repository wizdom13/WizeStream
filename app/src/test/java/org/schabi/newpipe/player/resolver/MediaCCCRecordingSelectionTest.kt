// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.resolver

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioStream

class MediaCCCRecordingSelectionTest {
    private fun audio(code: String) = AudioStream.Builder()
        .setId(code)
        .setContent("https://example.org/$code", true)
        .setAverageBitrate(128)
        .setMediaFormat(MediaFormat.MP3)
        .setAudioLocale(code)
        .build()

    @Test
    fun onlyMultilingualCccOverridesEmbeddedAudio() {
        val ccc = ServiceList.MediaCCC.serviceId
        val en = audio("en")
        val de = audio("de")
        val tracks = listOf(de, en)
        assertTrue(VideoPlaybackResolver.useCccAudio(ccc, tracks, en))
        assertTrue(VideoPlaybackResolver.useCccAudio(ccc, tracks, de))
        assertFalse(VideoPlaybackResolver.useCccAudio(ccc, listOf(en, en), en))
        assertFalse(VideoPlaybackResolver.useCccAudio(ccc, tracks, null))
        assertFalse(VideoPlaybackResolver.useCccAudio(ServiceList.YouTube.serviceId, tracks, en))
    }
}
