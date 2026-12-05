package org.schabi.newpipe.settings

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.downloader.StreamingResponse
import org.schabi.newpipe.settings.InvidiousInstanceDirectory.ResponseFailure

class InvidiousInstanceDirectoryTest {
    @Test
    fun loadRetainsHttpStatusAndRequestsOnlyTheOfficialDirectory() {
        for (status in listOf(403, 429, 503)) {
            val requests = mutableListOf<String>()
            val error = assertThrows(ResponseFailure.Http::class.java) {
                InvidiousInstanceDirectory.load(downloader(status, "[]", requests = requests))
            }
            assertEquals(status, error.status)
            assertEquals(listOf("https://api.invidious.io/instances.json"), requests)
        }
    }

    @Test
    fun loadDistinguishesInvalidResponsesFromAnEmptyDirectory() {
        val responses = listOf(
            Triple("<html>Network sign-in</html>", "Text/HTML; charset=UTF-8", ResponseFailure.Reason.HTML),
            Triple("not JSON", "application/json", ResponseFailure.Reason.INVALID_JSON),
            Triple(" ".repeat(512_001), "application/json", ResponseFailure.Reason.TOO_LARGE)
        )
        for ((body, type, reason) in responses) {
            val error = assertThrows(ResponseFailure.Invalid::class.java) {
                InvidiousInstanceDirectory.load(downloader(200, body, type))
            }
            assertEquals(reason, error.reason)
        }
        assertTrue(InvidiousInstanceDirectory.load(downloader(200, "[]")).isEmpty())
    }

    @Test
    fun loadPreservesTransportFailuresForDiagnosis() {
        val cause = IOException("transport failed")
        val downloader = object : Downloader() {
            override fun execute(request: Request): Response = throw cause

            override fun executeAsync(request: Request, callback: AsyncCallback) = throw AssertionError("Unexpected async directory request")
        }
        assertSame(cause, assertThrows(IOException::class.java) { InvidiousInstanceDirectory.load(downloader) })
    }

    @Test
    fun keepsOnlyHealthyOfficialHttpsApiInstances() {
        val entries = InvidiousInstanceDirectory.parse(
            """
            [
              ["good.example", {
                "flag": "🇩🇪",
                "region": "de",
                "api": true,
                "type": "https",
                "uri": "HTTPS://GOOD.EXAMPLE/",
                "monitor": {
                  "uptime": 99.5,
                  "down": false,
                  "enabled": true,
                  "published": true,
                  "last_status": 200,
                  "ssl": {"valid": true}
                }
              }],
              ["no-api.example", {
                "api": false,
                "type": "https",
                "uri": "https://no-api.example",
                "monitor": {
                  "uptime": 100,
                  "down": false,
                  "enabled": true,
                  "published": true,
                  "last_status": 200,
                  "ssl": {"valid": true}
                }
              }],
              ["down.example", {
                "api": true,
                "type": "https",
                "uri": "https://down.example",
                "monitor": {
                  "uptime": 99,
                  "down": true,
                  "enabled": true,
                  "published": true,
                  "last_status": 503,
                  "ssl": {"valid": true}
                }
              }],
              ["low-uptime.example", {
                "api": true,
                "type": "https",
                "uri": "https://low-uptime.example",
                "monitor": {
                  "uptime": 89.9,
                  "down": false,
                  "enabled": true,
                  "published": true,
                  "last_status": 200,
                  "ssl": {"valid": true}
                }
              }],
              ["bad-tls.example", {
                "api": true,
                "type": "https",
                "uri": "https://bad-tls.example",
                "monitor": {
                  "uptime": 99,
                  "down": false,
                  "enabled": true,
                  "published": true,
                  "last_status": 200,
                  "ssl": {"valid": false}
                }
              }]
            ]
            """.trimIndent()
        )

        assertEquals(1, entries.size)
        assertEquals("https://good.example", entries.single().url)
        assertEquals("good.example", entries.single().host)
        assertEquals("🇩🇪", entries.single().flag)
        assertEquals("DE", entries.single().region)
        assertEquals(99.5, entries.single().uptime, 0.0)
    }

    @Test
    fun streamingReadStopsAtTheByteLimitAndClosesTheResponse() {
        var bytesRead = 0
        var closed = false
        val body = object : InputStream() {
            override fun read(): Int = throw AssertionError("Expected a bounded block read")

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                bytesRead += length
                buffer.fill(' '.code.toByte(), offset, offset + length)
                return length
            }

            override fun close() {
                closed = true
            }
        }
        val downloader = streamingDownloader(body)
        val error = assertThrows(ResponseFailure.Invalid::class.java) {
            InvidiousInstanceDirectory.load(downloader)
        }
        assertEquals(ResponseFailure.Reason.TOO_LARGE, error.reason)
        assertEquals(InvidiousInstanceDirectory.MAX_RESPONSE_BYTES + 1, bytesRead)
        assertTrue(closed)
    }

    @Test
    fun oversizedContentLengthAndUnexpectedFinalUrlAreRejectedBeforeReading() {
        val body = object : InputStream() {
            override fun read(): Int = throw AssertionError("Unexpected response body read")
        }
        val tooLarge = assertThrows(ResponseFailure.Invalid::class.java) {
            InvidiousInstanceDirectory.load(
                streamingDownloader(body, mapOf("Content-Length" to listOf("512001")))
            )
        }
        assertEquals(ResponseFailure.Reason.TOO_LARGE, tooLarge.reason)
        val redirected = assertThrows(ResponseFailure.Invalid::class.java) {
            InvidiousInstanceDirectory.load(streamingDownloader(body, latestUrl = "https://other.example/instances.json"))
        }
        assertEquals(ResponseFailure.Reason.REDIRECT, redirected.reason)
        assertTrue(InvidiousInstanceDirectory.load(streamingDownloader(ByteArrayInputStream("[]".toByteArray()))).isEmpty())
    }

    private fun streamingDownloader(body: InputStream, headers: Map<String, List<String>> = emptyMap(), latestUrl: String = InvidiousInstanceDirectory.DIRECTORY_URL) = object : Downloader() {
        override fun execute(request: Request): Response = throw AssertionError("Expected streaming directory request")

        override fun executeAsync(request: Request, callback: AsyncCallback) = throw AssertionError("Unexpected async request")

        override fun getStreaming(request: Request, timeoutMs: Long): StreamingResponse {
            assertEquals(InvidiousInstanceDirectory.DIRECTORY_URL, request.url())
            assertEquals(false, request.followRedirects())
            assertEquals(InvidiousInstanceDirectory.REQUEST_TIMEOUT_MS, timeoutMs)
            return StreamingResponse(200, headers, body, latestUrl)
        }
    }

    private fun downloader(status: Int, body: String, type: String = "application/json", requests: MutableList<String> = mutableListOf()) = object : Downloader() {
        override fun execute(request: Request): Response {
            requests += request.url()
            return Response(status, "", mapOf("Content-Type" to listOf(type)), body, body.toByteArray(), request.url())
        }

        override fun executeAsync(request: Request, callback: AsyncCallback) = throw AssertionError("Unexpected async directory request")
    }
}
