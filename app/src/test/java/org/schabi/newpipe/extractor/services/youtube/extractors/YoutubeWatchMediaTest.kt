package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeWatchMediaTest {
    private val id = "wnj4d6YAs0E"
    private val url = "https://media.googlevideo.com/videoplayback"
    private val page = """
        var ytInitialPlayerResponse = {
          "videoDetails":{"videoId":"$id"},
          "playabilityStatus":{"status":"OK"},
          "streamingData":{"formats":[{"itag":18,"url":"$url"}]}
        };
    """.trimIndent()

    @Test
    fun watchPageRequiresMatchingPlayablePublicMedia() {
        assertNotNull(YoutubeWatchMedia.parse(page, id))
        assertNull(YoutubeWatchMedia.parse(page, "different"))
        assertNull(YoutubeWatchMedia.parse(page.replace("OK", "LOGIN_REQUIRED"), id))
        assertNull(YoutubeWatchMedia.parse(page.replace("media.googlevideo.com", "media.googlevideo.com.invalid"), id))
        assertNull(YoutubeWatchMedia.parse(page.replace("https:", "http:"), id))
        assertNull(YoutubeWatchMedia.parse(page.replace("18,", "18,\"drmFamilies\":[], "), id))
        assertNull(YoutubeWatchMedia.parse(page.take(80), id))
        assertNull(YoutubeWatchMedia.parse("console.log('x'); $page", id))
    }

    @Test
    fun ignoresTrailingStatementsAndBracesInsideStrings() {
        val script = page.replace("\"videoDetails\"", """"title":"text \" } {","videoDetails"""")
        assertNotNull(YoutubeWatchMedia.parse("$script window.extra = {};", id))
        assertNull(YoutubeWatchMedia.parse("var ytInitialPlayerResponse = null; $page", id))
    }

    @Test
    fun matchingManifestCanSupplyMissingConventionalVideo() {
        val hls = page.replace("\"formats\":[{\"itag\":18,\"url\":\"$url\"}]", "\"hlsManifestUrl\":\"$url\"")
        assertNotNull(YoutubeWatchMedia.parse(hls, id))
        assertNull(YoutubeWatchMedia.parse(hls.replace(url, ""), id))
    }

    @Test
    fun completeMediaFromAnotherClientPreventsAdditionalRecovery() {
        val offer = JsonParser.`object`().from("""{"serverAbrStreamingUrl":"$url","adaptiveFormats":[{"itag":137}]}""")
        val muxed = JsonParser.`object`().from("""{"formats":[{"itag":18,"url":"$url"}]}""")
        val hls = JsonParser.`object`().from("""{"hlsManifestUrl":"$url"}""")
        assertTrue(YoutubeMediaFormats.needsConventionalMedia(offer))
        assertFalse(YoutubeMediaFormats.needsConventionalMedia(offer, muxed))
        assertFalse(YoutubeMediaFormats.needsConventionalMedia(hls, offer))
    }

    @Test
    fun partialTracksDoNotBlockFallbackButComplementaryTracksDo() {
        val video = JsonParser.`object`().from(
            """{"serverAbrStreamingUrl":"$url","adaptiveFormats":[{"itag":137,"url":"$url"}]}"""
        )
        val audio = JsonParser.`object`().from(
            """{"adaptiveFormats":[{"itag":140,"url":"$url","audioSampleRate":"44100"}]}"""
        )
        assertTrue(YoutubeMediaFormats.needsConventionalMedia(video))
        assertFalse(YoutubeMediaFormats.adaptivePair(audio))
        assertTrue(YoutubeMediaFormats.adaptivePair(video, audio))
        assertFalse(YoutubeMediaFormats.needsConventionalMedia(video, audio))
        audio.getArray("adaptiveFormats").getObject(0)["audioSampleRate"] = "invalid"
        assertTrue(YoutubeMediaFormats.needsConventionalMedia(video, audio))
    }

    @Test
    fun producerRequiresAnEligiblePublicOfferAndCannotReplaceWorkingMedia() {
        val offer = page.replace(
            """"formats":[{"itag":18,"url":"$url"}]""",
            """"adaptiveFormats":[{"itag":140}],"serverAbrStreamingUrl":"$url""""
        )
        val unexpected = { error("Unexpected producer request") }
        assertNotNull(YoutubeWatchMedia.parse(page, id, producer = unexpected))
        for (blocked in listOf(
            offer.replace("OK", "LOGIN_REQUIRED"),
            offer.replace(id, "jNQXAC9IVRw"),
            offer.replace("serverAbrStreamingUrl", "missing"),
            offer.replace(""""itag":140""", """"itag":140,"drmTrackType":"protected""""),
            offer.replace(""""videoId":""", """"isLiveContent":true,"videoId":"""),
            offer.replace(""""videoId":""", """"isUpcoming":true,"videoId":"""),
            offer.replace(""""videoId":""", """"isPrivate":true,"videoId":""")
        )) {
            assertNull(YoutubeWatchMedia.parse(blocked, id, producer = unexpected))
        }
        val restricted = JsonParser.`object`().from(page.substringAfter(" = ").removeSuffix(";").replace("OK", "LOGIN_REQUIRED"))
        assertNull(YoutubeWatchMedia.parse(offer, id) { restricted })
    }
}
