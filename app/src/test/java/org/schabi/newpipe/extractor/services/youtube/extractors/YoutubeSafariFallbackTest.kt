package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.services.youtube.WatchDataCache

class YoutubeSafariFallbackTest {
    private val previousDownloader = NewPipe.getDownloader()
    private val previousLocalization = NewPipe.getPreferredLocalization()
    private val previousCountry = NewPipe.getPreferredContentCountry()
    private val video = "zeQupUJUVmg"
    private val type = YoutubeStreamExtractor::class.java
    private lateinit var extractor: YoutubeDiagnosticStreamExtractor
    private val android = response("UNPLAYABLE", JsonObject())
    private val candidate = JsonObject().apply { put("itag", 134) }
    private val safari = response("OK", candidate)

    @Before
    fun setUp() {
        NewPipe.init(mock(Downloader::class.java))
        extractor = YoutubeDiagnosticStreamExtractor(
            ServiceList.YouTube,
            ServiceList.YouTube.streamLHFactory.fromUrl("https://www.youtube.com/watch?v=$video"),
            WatchDataCache()
        )
        install("androidPlayerResponse", android)
        install("androidStreamingData", android.getObject("streamingData"))
        install("visionOsPlayerResponse", response("UNPLAYABLE"))
        install("iosPlayerResponse", JsonObject())
        install("safariPlayerResponse", safari)
        install("safariStreamingData", safari.getObject("streamingData"))
        install(
            "tvHtml5EmbedPlayerResponse",
            JsonObject().apply {
                put("playabilityStatus", JsonObject().apply { put("status", "LOGIN_REQUIRED") })
            }
        )
    }

    @After
    fun restore() {
        NewPipe.init(previousDownloader, previousLocalization, previousCountry)
    }

    @Test
    fun nineAdaptiveEntriesWithoutUrlsLeaveAndroidAsErrorSource() {
        assertFalse(select())
        type.getDeclaredMethod("selectPrimaryErrorResponse", String::class.java).apply {
            isAccessible = true
        }.invoke(extractor, video)
        assertSame(android, extractor.playerResponse)
        assertTrue(diagnostics().contains("safari{response=true,selected=false,videoIdMatch=true,status=OK"))
        assertTrue(diagnostics().contains("adaptiveFormats=9,directUrls=0,cipherUrls=0,hls=false,dash=false,sabr=true"))
    }

    @Test
    fun directSafariUrlWinsAndStaysOutOfDiagnostics() {
        candidate["url"] = "https://media.example/video?private=value"
        assertTrue(select())
        assertSame(safari, extractor.playerResponse)
        val report = diagnostics()
        assertTrue(report.contains("adaptiveFormats=9,directUrls=1,cipherUrls=0"))
        assertFalse(report.contains("media.example"))
        assertFalse(report.contains("private"))
    }

    @Test
    fun invalidFieldsDoNotMaskAValidSignatureCipher() {
        candidate["url"] = " "
        candidate["cipher"] = "url=%XX"
        candidate["signatureCipher"] = "sp=sig&s=secret"
        assertFalse(select())
        assertNull(YoutubeFormatSource.from(candidate))
        candidate["signatureCipher"] = "url=https%3A%2F%2Fmedia.example%2Fv%3Fx%3D1&sp=sig&s=secret"
        assertTrue(select())
        assertSame(safari, extractor.playerResponse)
        assertEquals("https://media.example/v?x=1&sig=SIGNATURE_PLACEHOLDER", YoutubeFormatSource.from(candidate)?.url)
        val report = diagnostics()
        assertTrue(report.contains("adaptiveFormats=9,directUrls=0,cipherUrls=1"))
        assertFalse(report.contains("secret"))
    }

    @Test
    fun safariCandidatePreservesPaddedFieldsAndStartsAMissingQuery() {
        candidate["signatureCipher"] = "url=https%3A%2F%2Fmedia.example%2Fvideo&sp=sig&s=opaque=="
        assertTrue(select())
        assertSame(safari, extractor.playerResponse)
        val source = YoutubeFormatSource.from(candidate)
        assertEquals("https://media.example/video?sig=SIGNATURE_PLACEHOLDER", source?.url)
        assertEquals("opaque==", source?.signature)
        assertFalse(diagnostics().contains("opaque"))
    }

    @Test
    fun safariUrlWithAnExistingQueryPreservesEqualsSigns() {
        candidate["cipher"] = "url=https%3A%2F%2Fmedia.example%2Fvideo%3Fid=abc=&sp=sig&s=test"
        assertTrue(select())
        assertEquals("https://media.example/video?id=abc=&sig=SIGNATURE_PLACEHOLDER", YoutubeFormatSource.from(candidate)?.url)
    }

    private fun response(status: String, last: JsonObject? = null) = JsonObject().apply {
        put("videoDetails", JsonObject().apply { put("videoId", video) })
        put("playabilityStatus", JsonObject().apply { put("status", status) })
        if (last != null) {
            put(
                "streamingData",
                JsonObject().apply {
                    put("serverAbrStreamingUrl", "https://media.example/sabr")
                    put(
                        "adaptiveFormats",
                        JsonArray().apply {
                            repeat(8) { add(JsonObject()) }
                            add(last)
                        }
                    )
                }
            )
        }
    }

    private fun install(name: String, value: JsonObject) {
        type.getDeclaredField(name).apply { isAccessible = true }.set(extractor, value)
    }

    private fun select() = type.getDeclaredMethod("selectPlayablePlayerResponse", String::class.java).apply {
        isAccessible = true
    }.invoke(extractor, video) as Boolean

    private fun diagnostics() = extractor.javaClass.getDeclaredMethod("buildDiagnostics").apply {
        isAccessible = true
    }.invoke(extractor) as String
}
