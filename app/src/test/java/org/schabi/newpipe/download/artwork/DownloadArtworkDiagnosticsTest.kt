/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download.artwork

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Proxy
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.Base64
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousBackend
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.get.AudioArtworkFinalizer
import us.shandian.giga.get.DownloadMission

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DownloadArtworkDiagnosticsTest {
    @get:Rule val temporary = TemporaryFolder()
    private val previousDownloader = DownloaderImpl.getInstance()
    private val previousInvidious = InvidiousBackend.isEnabled()
    private val previousInstance = runCatching { InvidiousBackend.getInstance() }.getOrDefault("")
    private lateinit var downloader: DownloaderImpl
    private val responses = mutableMapOf<String, Pair<ByteArray, String?>>()
    private val requestedPaths = mutableListOf<String>()

    @Before
    fun configureTransport() {
        ShadowLog.clear()
        InvidiousBackend.configure(false, "")
        downloader = DownloaderImpl.init(
            OkHttpClient.Builder().proxy(Proxy.NO_PROXY).addInterceptor { chain ->
                val path = chain.request().url.encodedPath
                requestedPaths += path
                if (path == "/timeout") throw SocketTimeoutException("Private URL: ${chain.request().url}")
                val body = responses[path]?.first ?: when (path) {
                    "/valid" -> fixture("cover.jpg")
                    "/malformed" -> byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 1)
                    else -> "unsupported image".toByteArray()
                }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(if (path == "/missing") 404 else 200).message("Fixture")
                    .body(body.toResponseBody(responses[path]?.second?.toMediaTypeOrNull())).build()
            }
        )
    }

    @After
    fun restoreTransport() {
        downloader.client.dispatcher.cancelAll()
        downloader.client.connectionPool.evictAll()
        downloader.client.dispatcher.executorService.shutdownNow()
        DownloaderImpl::class.java.getDeclaredField("instance").apply { isAccessible = true }
            .set(null, previousDownloader)
        InvidiousBackend.configure(previousInvidious, previousInstance)
    }

    @Test
    fun youtubeProbesMaxresWithoutDiscardingTheAdvertisedFallbackOrTrustingItsResolution() {
        val id = "abcdefghijk"
        val advertised = url("valid")
        val maxres = "https://i.ytimg.com/vi/$id/maxresdefault.jpg"
        val info = StreamInfo(ServiceList.YouTube.serviceId, id, "https://www.youtube.com/watch?v=$id", "Video").apply {
            thumbnails = listOf(Image(advertised, 480, 640, Image.ResolutionLevel.MEDIUM))
        }
        val candidates = DownloadArtworkRequest.candidateUrls(info)
        assertEquals(listOf(advertised, maxres), candidates)
        val request = DownloadArtworkRequest("mp3", ArrayList(candidates))

        // A maxres URL can return a small placeholder; keep the larger advertised image.
        responses["/vi/$id/maxresdefault.jpg"] = webp(120, 90) to "image/webp"
        assertArrayEquals(fixture("cover.jpg"), DownloadArtworkImages.fetch(request) { false }!!.bytes)

        // A real larger result wins based on its decoded dimensions.
        responses["/vi/$id/maxresdefault.jpg"] = webp(1800, 1000) to "image/webp"
        val selected = DownloadArtworkImages.fetch(request) { false }!!
        assertEquals(1800 to 1000, DownloadArtworkImages.dimensions(selected))
    }

    @Test
    fun maxresProbeIsBoundedDeduplicatedAndRestrictedToValidYoutubeIds() {
        val id = "abcdefghijk"
        val maxres = "https://i.ytimg.com/vi/$id/maxresdefault.jpg"
        val images = listOf(Image(maxres, 720, 1280, Image.ResolutionLevel.HIGH)) +
            (1..8).map { Image(url("image$it"), 480, 640, Image.ResolutionLevel.MEDIUM) }
        val youtube = StreamInfo(ServiceList.YouTube.serviceId, id, "https://www.youtube.com/watch?v=$id", "Video").apply {
            thumbnails = images
        }
        val candidates = DownloadArtworkRequest.candidateUrls(youtube)
        assertEquals(6, candidates.size)
        assertEquals(1, candidates.count { it == maxres })
        val fallback = Image(url("valid"), 480, 640, Image.ResolutionLevel.MEDIUM)
        val other = StreamInfo(ServiceList.SoundCloud.serviceId, id, url("audio"), "Audio").apply {
            thumbnails = listOf(fallback)
        }
        val invalid = StreamInfo(ServiceList.YouTube.serviceId, "invalid/id?", url("video"), "Video").apply {
            thumbnails = listOf(fallback)
        }
        assertEquals(listOf(fallback.url), DownloadArtworkRequest.candidateUrls(other))
        assertEquals(listOf(fallback.url), DownloadArtworkRequest.candidateUrls(invalid))
        assertEquals("https://instance.example/vi/$id/maxres.jpg", InvidiousBackend.routeImage(maxres, "https://instance.example"))
    }

    @Test
    fun failedCandidatesExplainTheirReasonAndPreserveTheValidFallbackBytes() {
        responses["/unsupported"] = "private response body".toByteArray() to "image/private-secret; token=secret"
        val request = DownloadArtworkRequest("mp3", arrayListOf("missing", "timeout", "unsupported", "malformed", "valid").mapTo(arrayListOf()) { url(it) })
        val selected = DownloadArtworkImages.fetch(request) { false }

        assertArrayEquals(fixture("cover.jpg"), selected!!.bytes)
        assertEquals(1600 to 900, DownloadArtworkImages.dimensions(selected))
        assertNull(request.activeCall)
        assertTrue(logs().contains("thumbnail_http_error (HTTP 404)"))
        assertTrue(logs().contains("thumbnail_fetch_failed [SocketTimeoutException]"))
        assertTrue(logs().contains("thumbnail_format_unsupported (detected=unknown, response=other-image)"))
        assertTrue(logs().contains("thumbnail_invalid_or_exceeds_pixel_limit"))
        assertFalse(logs().contains("no_valid_thumbnail"))
        assertPrivateDetailsAbsent()
    }

    @Test
    fun compatibleArtworkRetainsOriginalEncodingDespiteMisleadingResponseTypes() {
        for (name in listOf("cover.jpg", "cover.png")) {
            val bytes = fixture(name)
            responses["/compatible"] = bytes to "image/webp"
            val request = DownloadArtworkRequest("m4a", arrayListOf(url("compatible")))

            val selected = DownloadArtworkImages.fetch(request) { false }

            assertArrayEquals(bytes, selected!!.bytes)
            assertEquals(if (name.endsWith("jpg")) "image/jpeg" else "image/png", selected.mimeType)
        }
        assertTrue(logs().isEmpty())
    }

    @Test
    fun webpArtworkIsConvertedWithoutChangingItsPixelsOrResolutionAndBestCandidateWins() {
        val webp = webp(1800, 900)
        responses["/webp"] = webp to "application/octet-stream"
        val request = DownloadArtworkRequest("mp3", arrayListOf(url("valid"), url("webp")))

        val selected = DownloadArtworkImages.fetch(request) { false }

        assertEquals("image/png", selected!!.mimeType)
        assertEquals(1800 to 900, DownloadArtworkImages.dimensions(selected))
        assertSamePixels(webp, selected.bytes)
        assertEquals(listOf("/valid", "/webp"), requestedPaths)
        assertTrue(logs().isEmpty())
    }

    @Test
    fun convertedWebpIsEmbeddedInRealMp3AndM4aDownloadsWithoutChangingTheAudio() {
        val webp = webp(32, 24)
        responses["/webp"] = webp to "image/webp"
        for (format in listOf("mp3", "m4a")) {
            val original = fixture("tone.$format")
            val output = temporary.newFile("webp.$format").apply { writeBytes(original) }
            val mission = mission(output).apply {
                artworkRequest = DownloadArtworkRequest(format, arrayListOf(url("webp")))
            }

            AudioArtworkFinalizer.finish(mission)

            assertTrue(mission.isFinished)
            assertTrue(mission.artworkRequest.completed)
            val result = output.readBytes()
            val cover = AudioArtworkTags.readCover(
                object : AudioArtworkTags.Source {
                    override val length: Long get() = result.size.toLong()
                    override fun read(position: Long, size: Int): ByteArray = result.copyOfRange(position.toInt(), position.toInt() + size)
                },
                format
            )!!
            assertEquals("image/png", cover.mimeType)
            assertEquals(32 to 24, DownloadArtworkImages.dimensions(cover))
            assertSamePixels(webp, cover.bytes)
            if (format == "mp3") {
                fun id3End(bytes: ByteArray) = 10 + (6..9).fold(0) { value, index -> (value shl 7) or (bytes[index].toInt() and 127) }
                assertArrayEquals(original.copyOfRange(id3End(original), original.size), result.copyOfRange(id3End(result), result.size))
            } else {
                var offset = 0
                while (String(original, offset + 4, 4) != "mdat") offset += ByteBuffer.wrap(original, offset, 4).int
                val end = offset + ByteBuffer.wrap(original, offset, 4).int
                assertArrayEquals(original.copyOfRange(offset, end), result.copyOfRange(offset, end))
            }
        }
        assertPrivateDetailsAbsent()
    }

    @Test
    fun oversizedAndNonImageCandidatesExplainTheirSafeCategoriesAndUseTheFallback() {
        responses["/large-webp"] = webp(2001, 2000) to "image/webp; filename=private"
        responses["/html"] = "<html>private request failed: secret</html>".toByteArray() to "text/html; charset=utf-8"
        responses["/large-body"] = ByteArray(AudioArtwork.MAX_BYTES + 1) to "image/webp"
        val request = DownloadArtworkRequest("mp3", arrayListOf("large-webp", "html", "large-body", "valid").mapTo(arrayListOf()) { url(it) })

        val selected = DownloadArtworkImages.fetch(request) { false }

        assertArrayEquals(fixture("cover.jpg"), selected!!.bytes)
        assertTrue(logs().contains("thumbnail_conversion_exceeds_pixel_limit (detected=webp, response=webp)"))
        assertTrue(logs().contains("thumbnail_format_unsupported (detected=unknown, response=html)"))
        assertTrue(logs().contains("thumbnail_exceeds_byte_limit"))
        assertFalse(logs().contains("no_valid_thumbnail"))
        assertPrivateDetailsAbsent()
    }

    @Test
    fun cancelledArtworkDoesNotStartANetworkRequestOrPublishAFailure() {
        val request = DownloadArtworkRequest("mp3", arrayListOf(url("valid")))

        assertNull(DownloadArtworkImages.fetch(request) { true })

        assertTrue(requestedPaths.isEmpty())
        assertNull(request.activeCall)
        assertTrue(logs().isEmpty())
    }

    @Test
    fun cancellationDuringLaterCandidateDiscardsEarlierArtwork() {
        val request = DownloadArtworkRequest("mp3", arrayListOf(url("valid"), url("second")))
        assertNull(DownloadArtworkImages.fetch(request) { "/second" in requestedPaths })
        assertEquals(listOf("/valid", "/second"), requestedPaths)
        assertNull(request.activeCall)
        assertTrue(logs().isEmpty())
    }

    @Test
    fun cancellationWithoutCandidatesDoesNotPublishFailure() {
        assertNull(DownloadArtworkImages.fetch(DownloadArtworkRequest("mp3", arrayListOf())) { true })
        assertTrue(requestedPaths.isEmpty())
        assertTrue(logs().isEmpty())
    }

    @Test
    fun missingArtworkFinishesTheAudioDownloadWithoutChangingItsBytes() {
        val original = fixture("tone.mp3")
        val output = temporary.newFile("private-title.mp3").apply { writeBytes(original) }
        val mission = mission(output).apply {
            artworkRequest = DownloadArtworkRequest("mp3", arrayListOf(url("missing")))
        }

        AudioArtworkFinalizer.finish(mission)

        assertTrue(mission.isFinished)
        assertTrue(mission.artworkRequest.completed)
        assertArrayEquals(original, output.readBytes())
        assertTrue(logs().contains("no_valid_thumbnail"))
        assertPrivateDetailsAbsent()
    }

    @Test
    fun rejectedImageContentStillFinishesAnM4aDownloadWithoutChangingItsBytes() {
        responses["/html"] = "<html>private authentication response: secret</html>".toByteArray() to "text/html"
        val original = fixture("tone.m4a")
        val output = temporary.newFile("private-title.m4a").apply { writeBytes(original) }
        val mission = mission(output).apply {
            artworkRequest = DownloadArtworkRequest("m4a", arrayListOf(url("html")))
        }

        AudioArtworkFinalizer.finish(mission)

        assertTrue(mission.isFinished)
        assertTrue(mission.artworkRequest.completed)
        assertArrayEquals(original, output.readBytes())
        assertTrue(logs().contains("thumbnail_format_unsupported (detected=unknown, response=html)"))
        assertTrue(logs().contains("no_valid_thumbnail"))
        assertPrivateDetailsAbsent()
    }

    @Test
    fun rejectedEmbeddingFinishesTheDownloadAndExplainsTheNonfatalFailure() {
        val original = "An unsupported audio container".toByteArray()
        val output = temporary.newFile("private-title.mp3").apply { writeBytes(original) }
        val mission = mission(output).apply {
            artworkRequest = DownloadArtworkRequest("mp3", arrayListOf()).apply {
                sourceCover = AudioArtwork(fixture("cover.jpg"), "image/jpeg")
            }
        }

        AudioArtworkFinalizer.finish(mission)

        assertTrue(mission.isFinished)
        assertArrayEquals(original, output.readBytes())
        assertTrue(logs().contains("embedding_rejected") || logs().contains("embedding_failed"))
        assertPrivateDetailsAbsent()
    }

    private fun mission(output: File): DownloadMission = DownloadMission(
        arrayOf(url("private-audio")),
        StoredFileHelper(RuntimeEnvironment.getApplication(), null, Uri.fromFile(output), "audio"),
        'a',
        null
    ).apply {
        current = urls.size
        metadata = File(temporary.root, "pending")
    }

    private fun url(path: String) = "https://private.example/$path?token=secret"

    private fun fixture(name: String): ByteArray = Base64.getMimeDecoder().decode(
        checkNotNull(javaClass.getResourceAsStream("/audio-artwork/$name.base64")).use { it.readBytes() }
    )

    @Suppress("DEPRECATION")
    private fun webp(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.argb(128, 32, 128, 224))
            bitmap.setPixel(0, 0, Color.RED)
            return ByteArrayOutputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.WEBP, 100, it))
                it.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun assertSamePixels(source: ByteArray, converted: ByteArray) {
        val original = BitmapFactory.decodeByteArray(source, 0, source.size)
        val restored = BitmapFactory.decodeByteArray(converted, 0, converted.size)
        try {
            assertEquals(original.width, restored.width)
            assertEquals(original.height, restored.height)
            assertEquals(original.hasAlpha(), restored.hasAlpha())
            assertTrue(original.sameAs(restored))
        } finally {
            original.recycle()
            restored.recycle()
        }
    }

    private fun logs() = ShadowLog.getLogsForTag(DownloadArtworkDiagnostics.TAG).joinToString("\n") { it.msg }

    private fun assertPrivateDetailsAbsent() {
        assertFalse(logs().contains("private"))
        assertFalse(logs().contains("secret"))
        assertTrue(ShadowLog.getLogsForTag(DownloadArtworkDiagnostics.TAG).all { it.throwable == null })
    }
}
