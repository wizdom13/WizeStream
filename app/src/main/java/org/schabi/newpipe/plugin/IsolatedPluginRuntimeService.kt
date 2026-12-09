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

/** Non-exported isolated-process boundary. Production plugin registration still awaits qualification. */
@RequiresApi(Build.VERSION_CODES.P)
class IsolatedPluginRuntimeService : Service() {
    private val runtime by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) PluginSandboxRuntimeDispatch(this) else null
    }

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code !in TRANSACTIONS) return super.onTransact(code, data, reply, flags)
            if (reply == null || flags and IBinder.FLAG_ONEWAY != 0 ||
                !Process.isIsolated() || Binder.getCallingUid() != applicationInfo.uid
            ) {
                return false
            }
            // Execute plugin code under this isolated UID, not the incoming caller identity.
            val identity = Binder.clearCallingIdentity()
            try {
                if (code != PluginSandboxWire.TRANSACT_QUERY) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
                    val dispatcher = runtime ?: return false
                    return when (code) {
                        PluginSandboxSessionWire.TRANSACT_IDENTIFY -> {
                            if (dispatcher.hasAttempted()) return false
                            PluginSandboxSessionWire.readIdentify(data)
                            PluginSandboxSessionWire.writeIdentity(reply, Process.myUid())
                            true
                        }

                        PluginSandboxSessionWire.TRANSACT_PREPARE ->
                            dispatcher.prepare(PluginSandboxSessionWire.readPrepare(data))

                        PluginSandboxExecutableWire.TRANSACT_EXECUTABLE -> dispatcher.load(data)

                        PluginSandboxExtractorWire.TRANSACT_EXTRACT -> {
                            val request = PluginSandboxExtractorWire.readRequest(data)
                            PluginSandboxExtractorWire.writeResult(reply, request, dispatcher.extract(request))
                            true
                        }

                        else -> false
                    }
                }
                val request = PluginSandboxWire.readRequest(data)
                val dispatcher = runtime
                val response = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && dispatcher?.hasAttempted() == true) {
                    dispatcher.query(request)
                } else {
                    // Retain the original fixed-fixture probe for existing Android 9+ tests only.
                    val items = when (request.operation) {
                        PluginSandboxWire.SEARCH -> listOf(PluginSandboxWire.Stream(FIXTURE_URL, request.value, 42L))

                        PluginSandboxWire.STREAM -> if (request.value == FIXTURE_URL) {
                            listOf(PluginSandboxWire.Stream(FIXTURE_URL, "Fixture", 42L))
                        } else {
                            emptyList()
                        }

                        else -> return false
                    }
                    PluginSandboxWire.Response(request.generation, request.id, request.operation, items)
                }
                PluginSandboxWire.writeResponse(reply, response)
                return true
            } catch (_: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && code != PluginSandboxWire.TRANSACT_QUERY) runtime?.close()
                return false
            } catch (_: LinkageError) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runtime?.close()
                return false
            } finally {
                Binder.restoreCallingIdentity(identity)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = binder.takeIf { Process.isIsolated() }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runtime?.close()
        super.onDestroy()
    }

    private companion object {
        const val FIXTURE_URL = "https://example.invalid/fixture"
        val TRANSACTIONS = setOf(
            PluginSandboxWire.TRANSACT_QUERY,
            PluginSandboxExecutableWire.TRANSACT_EXECUTABLE,
            PluginSandboxSessionWire.TRANSACT_IDENTIFY,
            PluginSandboxSessionWire.TRANSACT_PREPARE,
            PluginSandboxExtractorWire.TRANSACT_EXTRACT
        )
    }
}
