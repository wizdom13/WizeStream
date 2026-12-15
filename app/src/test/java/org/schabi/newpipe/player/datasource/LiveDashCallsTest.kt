/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.datasource

import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveDashCallsTest {
    @Test
    fun manifestAndChunkShareOneSocketAndReportServerClose() {
        val logs = CopyOnWriteArrayList<String>()
        val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).callTimeout(5, TimeUnit.SECONDS).build()
        val manifest = LiveDashCalls(true, { client }) { logs.add(it) }
        val chunk = LiveDashCalls(false, { client }) { logs.add(it) }
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5000
            val worker = thread(isDaemon = true) {
                server.accept().use { socket ->
                    socket.soTimeout = 5000
                    val reader = socket.getInputStream().bufferedReader()
                    for (policy in listOf("keep-alive", "close")) {
                        while (!reader.readLine().isNullOrEmpty()) {
                            // Consume the current request headers.
                        }
                        val reply = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: $policy\r\n\r\nok"
                        socket.getOutputStream().write(reply.toByteArray())
                        socket.getOutputStream().flush()
                    }
                }
            }
            val request = Request.Builder()
                .url("http://127.0.0.1:${server.localPort}/private?marker=hidden")
                .header("X-Fixture", "confidential")
                .build()
            for (factory in listOf(manifest, chunk)) {
                factory.newCall(request).execute().use { assertEquals("ok", it.body.string()) }
            }
            worker.join(5000)
            assertFalse(worker.isAlive)
        }
        assertEquals(2, logs.size)
        assertTrue(logs[0].contains("kind=manifest result=end"))
        assertTrue(logs[0].contains("connects=1 tls=0 acquired=1"))
        assertTrue(logs[1].contains("kind=chunk result=end"))
        assertTrue(logs[1].contains("connects=0 tls=0 acquired=1"))
        assertTrue(logs[1].contains("closeRequested=true"))
        val ids = logs.map { it.substringAfter("connection=").substringBefore(" ") }
        assertEquals(ids[0], ids[1])
        for (value in listOf("127.0.0.1", "private", "hidden", "X-Fixture", "confidential")) {
            assertFalse(logs.any { it.contains(value) })
        }
    }

    @Test
    fun changesOfManagedClientTakeEffectWithoutExposingFailureMessages() {
        val logs = mutableListOf<String>()
        var current = OkHttpClient.Builder().addInterceptor { throw IOException("private address") }.build()
        val calls = LiveDashCalls(true, { current }) { logs.add(it) }
        val request = Request.Builder().url("https://example.invalid/private").build()
        assertThrows(IOException::class.java) { calls.newCall(request).execute().close() }
        current = OkHttpClient.Builder().addInterceptor { throw IOException("updated route") }.build()
        val error = assertThrows(IOException::class.java) { calls.newCall(request).execute().close() }
        assertEquals("updated route", error.message)
        assertEquals(2, logs.size)
        assertTrue(logs.all { it.contains("result=failed") && !it.contains("private") && !it.contains("updated route") })
    }
}
