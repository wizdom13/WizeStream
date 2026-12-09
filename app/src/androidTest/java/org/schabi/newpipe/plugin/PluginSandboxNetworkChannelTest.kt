/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.os.Parcel
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PluginSandboxNetworkChannelTest {
    @Test
    fun matchingGenerationUsesPrivateChannelAndRetiresOnce() {
        var calls = 0
        var retired = 0
        val bytes = "fixture".toByteArray()
        val channel = PluginSandboxNetworkChannel(7, Process.myUid(), { method, url ->
            assertEquals("GET", method)
            assertEquals("https://media.example.com/", url)
            calls++
            PluginSandboxNetworkExchange.Result(200, bytes)
        }, { retired++ })
        val client = PluginSandboxNetworkClient(channel, 7)
        assertArrayEquals(bytes, client.fetch("GET", "https://media.example.com/").body)
        assertEquals(1, calls)
        channel.close()
        channel.close()
        assertEquals(1, retired)
        assertThrows(IOException::class.java) { client.fetch("GET", "https://media.example.com/") }
        assertEquals(1, calls)
    }

    @Test
    fun wrongCallerOrGenerationCannotInvokeHostFetch() {
        var calls = 0
        for ((uid, generation) in listOf(Process.myUid() + 1 to 7L, Process.myUid() to 8L)) {
            PluginSandboxNetworkChannel(7, uid, { _, _ ->
                calls++
                PluginSandboxNetworkExchange.Result(200, byteArrayOf())
            }, {}).use { channel ->
                assertThrows(IOException::class.java) {
                    PluginSandboxNetworkClient(channel, generation).fetch("GET", "https://media.example.com/")
                }
            }
        }
        assertEquals(0, calls)
    }

    @Test
    fun replayedRequestCannotInvokeHostFetchAgain() {
        var calls = 0
        PluginSandboxNetworkChannel(7, Process.myUid(), { _, _ ->
            calls++
            PluginSandboxNetworkExchange.Result(200, byteArrayOf())
        }, {}).use { channel ->
            val request = PluginSandboxNetworkWire.Request(7, 1, "GET", "https://media.example.com/")
            repeat(2) { attempt ->
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    PluginSandboxNetworkWire.writeRequest(data, request)
                    val accepted = channel.transact(PluginSandboxNetworkWire.TRANSACT_FETCH, data, reply, 0)
                    if (attempt == 0) assertTrue(accepted) else assertFalse(accepted)
                } finally {
                    data.recycle()
                    reply.recycle()
                }
            }
            assertEquals(1, calls)
        }
    }

    @Test
    fun oversizedReplyIsRejectedBeforeBodyAllocation() {
        val request = PluginSandboxNetworkWire.Request(7, 1, "GET", "https://media.example.com/")
        val reply = Parcel.obtain()
        try {
            reply.writeInt(1)
            reply.writeLong(7)
            reply.writeLong(1)
            reply.writeInt(200)
            reply.writeInt(Int.MAX_VALUE)
            reply.setDataPosition(0)
            assertThrows(IllegalArgumentException::class.java) {
                PluginSandboxNetworkWire.readResult(reply, request)
            }
        } finally {
            reply.recycle()
        }
    }
}
