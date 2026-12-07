/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 28)
class IsolatedPluginProbeTest {
    @Test
    fun isolatedRuntimeCannotReadHostFixtureOrConnectToLoopbackButCanReadGrantedDescriptor() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent().setClassName(context, "org.schabi.newpipe.plugin.IsolatedPluginProbeService")
        assumeTrue("Debug-only isolated probe", context.packageManager.resolveService(intent, 0) != null)
        val fixture = File(context.filesDir, FIXTURE)
        fixture.writeBytes(byteArrayOf(FIXTURE_BYTE.toByte()))
        try {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { listener ->
                val connected = CountDownLatch(1)
                val returned = CountDownLatch(1)
                var remote: Messenger? = null
                var flags = 0
                var uid = Process.myUid()
                val reply = Messenger(
                    Handler(Looper.getMainLooper()) { message ->
                        if (message.what == RESULT) {
                            flags = message.arg1
                            uid = message.arg2
                            returned.countDown()
                        }
                        true
                    }
                )
                val connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                        remote = Messenger(binder)
                        connected.countDown()
                    }

                    override fun onServiceDisconnected(name: ComponentName) = Unit
                }
                assertTrue(context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
                try {
                    assertTrue("isolated service did not bind", connected.await(10, TimeUnit.SECONDS))
                    ParcelFileDescriptor.open(fixture, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                        val message = Message.obtain(null, PROBE, listener.localPort, 0)
                        message.replyTo = reply
                        message.data = Bundle().apply {
                            putParcelable(DESCRIPTOR, descriptor)
                        }
                        checkNotNull(remote).send(message)
                    }
                    assertTrue("isolated service did not reply", returned.await(10, TimeUnit.SECONDS))
                    assertNotEquals(Process.myUid(), uid)
                    assertEquals(ALL_CHECKS, flags)
                } finally {
                    context.unbindService(connection)
                }
            }
        } finally {
            fixture.delete()
        }
    }

    private companion object {
        const val FIXTURE = "isolated-plugin-probe.fixture"
        const val FIXTURE_BYTE = 73
        const val DESCRIPTOR = "fixture_descriptor"
        const val PROBE = 1
        const val RESULT = 2
        const val ALL_CHECKS = 63
    }
}
