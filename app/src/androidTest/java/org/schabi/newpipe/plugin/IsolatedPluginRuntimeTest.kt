/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 28)
class IsolatedPluginRuntimeTest {
    @Test
    fun isolatedServiceReturnsBoundedDataOnlySearchAndStreamResults() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val connected = CountDownLatch(1)
        var remote: IBinder? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                remote = binder
                connected.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        assertTrue(context.bindService(Intent(context, IsolatedPluginRuntimeService::class.java), connection, Context.BIND_AUTO_CREATE))
        try {
            assertTrue(connected.await(10, TimeUnit.SECONDS))
            val binder = requireNotNull(remote)
            val search = PluginSandboxWire.Request(1, 1, PluginSandboxWire.SEARCH, "Sample")
            val found = query(binder, search)
            assertEquals("Sample", found.streams.single().title)
            val stream = query(binder, PluginSandboxWire.Request(1, 2, PluginSandboxWire.STREAM, found.streams.single().url))
            assertEquals(42L, stream.streams.single().duration)
            val invalid = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                invalid.writeInterfaceToken(PluginSandboxWire.DESCRIPTOR)
                invalid.writeInt(999)
                assertFalse(binder.transact(PluginSandboxWire.TRANSACT_QUERY, invalid, reply, 0))
            } finally {
                invalid.recycle()
                reply.recycle()
            }
        } finally {
            context.unbindService(connection)
        }
    }

    @Test
    fun hostRejectsStaleAndOversizedResponsesBeforeMaterializingResults() {
        val expected = PluginSandboxWire.Request(2, 7, PluginSandboxWire.SEARCH, "Sample")
        val parcel = Parcel.obtain()
        try {
            PluginSandboxWire.writeResponse(parcel, PluginSandboxWire.Response(1, 7, PluginSandboxWire.SEARCH, emptyList()))
            parcel.setDataPosition(0)
            assertThrows(IllegalArgumentException::class.java) { PluginSandboxWire.readResponse(parcel, expected) }
            parcel.setDataSize(0)
            parcel.setDataPosition(0)
            parcel.writeInt(PluginSandboxWire.VERSION)
            parcel.writeLong(expected.generation)
            parcel.writeLong(expected.id)
            parcel.writeInt(expected.operation)
            parcel.writeInt(Int.MAX_VALUE)
            parcel.setDataPosition(0)
            assertThrows(IllegalArgumentException::class.java) { PluginSandboxWire.readResponse(parcel, expected) }
        } finally {
            parcel.recycle()
        }
    }

    private fun query(binder: IBinder, request: PluginSandboxWire.Request): PluginSandboxWire.Response {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            PluginSandboxWire.writeRequest(data, request)
            assertTrue(binder.transact(PluginSandboxWire.TRANSACT_QUERY, data, reply, 0))
            reply.setDataPosition(0)
            return PluginSandboxWire.readResponse(reply, request)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}
