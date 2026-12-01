/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download.artwork

import android.app.Application
import android.net.Uri
import java.io.File
import java.net.Proxy
import java.net.SocketTimeoutException
import java.util.Base64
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
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousBackend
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

    @Before
    fun configureTransport() {
        ShadowLog.clear()
        InvidiousBackend.configure(false, "")
        downloader = DownloaderImpl.init(
            OkHttpClient.Builder().proxy(Proxy.NO_PROXY).addInterceptor { chain ->
                val path = chain.request().url.encodedPath
                if (path == "/timeout") throw SocketTimeoutException("Private URL: ${chain.request().url}")
                val body = when (path) {
                    "/valid" -> fixture("cover.jpg")
                    "/malformed" -> byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 1)
                    else -> "unsupported image".toByteArray()
                }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(if (path == "/missing") 404 else 200).message("Fixture")
                    .body(body.toResponseBody()).build()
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
    fun failedCandidatesExplainTheirReasonAndPreserveTheValidFallbackBytes() {
        val request = DownloadArtworkRequest("mp3", arrayListOf("missing", "timeout", "unsupported", "malformed", "valid").mapTo(arrayListOf()) { url(it) })
        val selected = DownloadArtworkImages.fetch(request) { false }

        assertArrayEquals(fixture("cover.jpg"), selected!!.bytes)
        assertEquals(1600 to 900, DownloadArtworkImages.dimensions(selected))
        assertNull(request.activeCall)
        assertTrue(logs().contains("thumbnail_http_error (HTTP 404)"))
        assertTrue(logs().contains("thumbnail_fetch_failed [SocketTimeoutException]"))
        assertTrue(logs().contains("thumbnail_format_unsupported"))
        assertTrue(logs().contains("thumbnail_invalid_or_exceeds_pixel_limit"))
        assertFalse(logs().contains("no_valid_thumbnail"))
        assertPrivateDetailsAbsent()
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

    private fun logs() = ShadowLog.getLogsForTag(DownloadArtworkDiagnostics.TAG).joinToString("\n") { it.msg }

    private fun assertPrivateDetailsAbsent() {
        assertFalse(logs().contains("private"))
        assertFalse(logs().contains("secret"))
        assertTrue(ShadowLog.getLogsForTag(DownloadArtworkDiagnostics.TAG).all { it.throwable == null })
    }
}
