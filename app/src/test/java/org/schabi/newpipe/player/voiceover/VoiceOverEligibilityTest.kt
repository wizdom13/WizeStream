/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.voiceover

import com.grack.nanojson.JsonParser
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.verifyNoInteractions
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.services.youtube.WatchDataCache
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType

class VoiceOverEligibilityTest {
    @Test
    fun actualYoutubePrivacyParsingRejectsPrivateVideosEvenWhenTheyAreNotUnlisted() {
        val downloader = mock(Downloader::class.java)
        // Supply the constructor dependency without fetching or changing NewPipe's global TLS setup.
        mockStatic(NewPipe::class.java).use { newPipe ->
            newPipe.`when`<Downloader> { NewPipe.getDownloader() }.thenReturn(downloader)
            val cases = listOf(
                Triple(false, false, StreamExtractor.Privacy.PUBLIC),
                Triple(false, true, StreamExtractor.Privacy.UNLISTED),
                Triple(true, false, StreamExtractor.Privacy.PRIVATE),
                Triple(true, true, StreamExtractor.Privacy.PRIVATE)
            )
            for ((isPrivate, isUnlisted, expected) in cases) {
                val response = JsonParser.`object`().from(
                    """{"videoDetails":{"isPrivate":$isPrivate},"microformat":{"playerMicroformatRenderer":{"isUnlisted":$isUnlisted}}}"""
                )
                val extractor = YoutubeStreamExtractor(
                    ServiceList.YouTube,
                    ServiceList.YouTube.streamLHFactory.fromId(VIDEO_ID),
                    WatchDataCache()
                ).apply {
                    playerResponse = response
                    playerMicroFormatRenderer = response.getObject("microformat").getObject("playerMicroformatRenderer")
                }
                assertEquals(expected, extractor.privacy)
                val eligible = VoiceOverEligibility.video(video().apply { privacy = extractor.privacy }, false)
                if (expected == StreamExtractor.Privacy.PUBLIC) {
                    assertNotNull(eligible)
                } else {
                    assertNull("Extractor-classified $expected media must not leave the device", eligible)
                }
            }
            verifyNoInteractions(downloader)
        }
    }

    @Test
    fun publicFiniteYoutubeVideoWithUnknownSourceRemainsEligibleForAutoDetection() {
        val info = video()
        assertEquals(VoiceOverVideo(VIDEO_ID, 120, VoiceOverLanguages.AUTO), VoiceOverEligibility.video(info, false))
        info.languageInfo = Locale.forLanguageTag("pt-BR")
        assertEquals(VoiceOverLanguages.AUTO, VoiceOverEligibility.video(info, false)?.sourceLanguage)
        info.languageInfo = Locale.forLanguageTag("en-GB")
        assertEquals("en", VoiceOverEligibility.video(info, false)?.sourceLanguage)
    }

    @Test
    fun privateUnlistedUnknownAndMembersOnlyVideosCannotBeSentToTheProvider() {
        for (privacy in StreamExtractor.Privacy.values().filter { it != StreamExtractor.Privacy.PUBLIC }) {
            assertNull("$privacy must remain on the device", VoiceOverEligibility.video(video().apply { this.privacy = privacy }, false))
        }
        assertNull(VoiceOverEligibility.video(video().apply { privacy = null }, false))
        assertNull(VoiceOverEligibility.video(video().apply { setRequiresMembership(true) }, false))
        assertNull(VoiceOverEligibility.video(null, false))
    }

    @Test
    fun liveDynamicAudioOnlyAndPostLiveSourcesAreExcluded() {
        for (type in StreamType.values().filter { it != StreamType.VIDEO_STREAM }) {
            assertNull("$type must not be offered for finite-video translation", VoiceOverEligibility.video(video().apply { streamType = type }, false))
        }
        assertNull(VoiceOverEligibility.video(video(), true))
    }

    @Test
    fun localMediaAndOtherServicesCannotMasqueradeAsYoutubeThroughTheSameId() {
        for (service in listOf(-1, ServiceList.SoundCloud.serviceId, ServiceList.Vimeo.serviceId, ServiceList.FIRST_DYNAMIC_PLUGIN_ID)) {
            assertNull(VoiceOverEligibility.video(video(service), false))
        }
        for (id in listOf("", "short", "abcdefghijkl", "abcdefghij/", "https://youtube.com/watch?v=$VIDEO_ID")) {
            assertNull(VoiceOverEligibility.video(video(id = id), false))
        }
    }

    @Test
    fun durationBoundsIncludeTheSupportedEndpointsAndRejectMissingOrExcessiveLength() {
        for (duration in listOf(1L, 14_400L)) {
            assertNotNull(VoiceOverEligibility.video(video().apply { this.duration = duration }, false))
        }
        for (duration in listOf(Long.MIN_VALUE, -1L, 0L, 14_401L, Long.MAX_VALUE)) {
            assertNull(VoiceOverEligibility.video(video().apply { this.duration = duration }, false))
        }
    }

    private fun video(serviceId: Int = ServiceList.YouTube.serviceId, id: String = VIDEO_ID) = StreamInfo(
        serviceId,
        id,
        if (serviceId == -1) "file:///private/video.mp4" else "https://www.youtube.com/watch?v=$id",
        "Public video"
    ).apply {
        streamType = StreamType.VIDEO_STREAM
        privacy = StreamExtractor.Privacy.PUBLIC
        duration = 120
    }

    private companion object {
        const val VIDEO_ID = "abcdefghijk"
    }
}
