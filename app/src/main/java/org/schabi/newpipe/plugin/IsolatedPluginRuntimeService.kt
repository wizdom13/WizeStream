/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import androidx.annotation.RequiresApi

/** Real isolated-process IPC boundary. Only a fixed data fixture is enabled until broker acceptance. */
@RequiresApi(Build.VERSION_CODES.P)
class IsolatedPluginRuntimeService : Service() {
    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != PluginSandboxWire.TRANSACT_QUERY) return super.onTransact(code, data, reply, flags)
            if (reply == null || flags and IBinder.FLAG_ONEWAY != 0) return false
            return try {
                val request = PluginSandboxWire.readRequest(data)
                val items = when (request.operation) {
                    PluginSandboxWire.SEARCH -> listOf(PluginSandboxWire.Stream(FIXTURE_URL, request.value, 42L))

                    PluginSandboxWire.STREAM -> if (request.value == FIXTURE_URL) {
                        listOf(PluginSandboxWire.Stream(FIXTURE_URL, "Fixture", 42L))
                    } else {
                        emptyList()
                    }

                    else -> return false
                }
                PluginSandboxWire.writeResponse(
                    reply,
                    PluginSandboxWire.Response(request.generation, request.id, request.operation, items)
                )
                true
            } catch (_: RuntimeException) {
                // A malformed frame has no useful response. Do not expose exception or plugin data.
                false
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = binder.takeIf { Process.isIsolated() }

    private companion object {
        const val FIXTURE_URL = "https://example.invalid/fixture"
    }
}
