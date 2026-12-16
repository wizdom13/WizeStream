/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.app.Application
import android.net.Uri
import androidx.media3.datasource.DataSpec
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PluginSandboxMediaTransportTest {
    @Test
    fun unapprovedAndLocalMediaUrisNeverCreateNetworkCalls() {
        var attempted = false
        val source = PluginSandboxMediaTransport.factory(
            { _, _ -> false },
            {
                attempted = true
                error("Network must not open")
            },
            {}
        ).createDataSource()
        listOf("https://unapproved.example.com/video", "file:///private/data", "content://private/data").forEach {
            assertThrows(IOException::class.java) { source.open(DataSpec(Uri.parse(it))) }
        }
        assertFalse(attempted)
        source.close()
    }

    @Test
    fun retiringExchangeRejectsBufferedMediaWithoutWaitingForPeriodicGrantCheck() {
        var retired = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(byteArrayOf(1, 2, 3).toResponseBody()).build()
        }.build()
        val source = PluginSandboxMediaTransport.factory(
            { _, _ -> true },
            client::newCall,
            { it.cancel() },
            elapsed = { 1L },
            retired = { retired }
        ).createDataSource()
        try {
            source.open(DataSpec(Uri.parse("https://media.example.com/video")))
            val bytes = ByteArray(1)
            assertEquals(1, source.read(bytes, 0, 1))
            retired = true
            assertThrows(IOException::class.java) { source.read(bytes, 0, 1) }
            assertThrows(IOException::class.java) { source.open(DataSpec(Uri.parse("https://media.example.com/video"))) }
        } finally {
            source.close()
        }
    }

    @Test
    fun credentialHeadersAndRequestBodiesAreNeverAcceptedAsMediaOptions() {
        fun spec(headers: Map<String, String>) = DataSpec.Builder()
            .setUri(Uri.parse("https://media.example.com/video")).setHttpRequestHeaders(headers).build()
        assertTrue(PluginSandboxMediaTransport.safeHeaders(spec(mapOf("Range" to "bytes=0-9"))))
        for (header in listOf("Cookie", "Authorization", "Proxy-Authorization", "Host")) {
            assertFalse(PluginSandboxMediaTransport.safeHeaders(spec(mapOf(header to "fixture"))))
        }
        assertFalse(
            PluginSandboxMediaTransport.safeHeaders(
                DataSpec.Builder().setUri(Uri.parse("https://media.example.com/video"))
                    .setHttpMethod(DataSpec.HTTP_METHOD_POST).setHttpBody(byteArrayOf(1)).build()
            )
        )
    }
}
