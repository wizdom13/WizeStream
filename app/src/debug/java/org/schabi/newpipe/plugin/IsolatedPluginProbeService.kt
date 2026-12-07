/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.Manifest
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.annotation.RequiresApi
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import org.schabi.newpipe.App

/** Debug-only OS boundary experiment; no plugin execution or privileged host broker. */
@RequiresApi(Build.VERSION_CODES.P)
class IsolatedPluginProbeService : Service() {
    private val messenger = Messenger(
        Handler(Looper.getMainLooper()) { message ->
            if (message.what != PROBE) return@Handler false
            val reply = message.replyTo ?: return@Handler true
            var flags = 0
            if (Process.isIsolated()) flags = flags or ISOLATED
            if (runCatching { App.instance }.isFailure) flags = flags or STARTUP_SKIPPED
            if (checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_DENIED) {
                flags = flags or INTERNET_DENIED
            }

            // Only the fixed test fixture is probed, never an arbitrary path from IPC.
            val file = File(applicationInfo.dataDir, "files/$FIXTURE")
            if (runCatching { file.inputStream().use { it.read() } }.isFailure) {
                flags = flags or PRIVATE_FILE_DENIED
            }
            val port = message.arg1
            if (port in 1..65535 && runCatching {
                    Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 1000) }
                }.isFailure
            ) {
                flags = flags or SOCKET_DENIED
            }

            @Suppress("DEPRECATION")
            val descriptor = message.data.getParcelable<ParcelFileDescriptor>(DESCRIPTOR)
            if (descriptor != null && runCatching {
                    ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.read() == FIXTURE_BYTE }
                }.getOrDefault(false)
            ) {
                flags = flags or DESCRIPTOR_READ
            }
            runCatching { reply.send(Message.obtain(null, RESULT, flags, Process.myUid())) }
            true
        }
    )

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    companion object {
        const val FIXTURE = "isolated-plugin-probe.fixture"
        const val FIXTURE_BYTE = 73
        const val DESCRIPTOR = "fixture_descriptor"
        const val PROBE = 1
        const val RESULT = 2
        const val ISOLATED = 1
        const val STARTUP_SKIPPED = 2
        const val INTERNET_DENIED = 4
        const val PRIVATE_FILE_DENIED = 8
        const val SOCKET_DENIED = 16
        const val DESCRIPTOR_READ = 32
        const val ALL_CHECKS = 63
    }
}
