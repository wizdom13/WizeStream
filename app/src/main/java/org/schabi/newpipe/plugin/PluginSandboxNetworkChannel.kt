/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import java.io.IOException

/**
 * A private host Binder, never registered as an exported service. The owner must supply
 * the verified isolated process UID, not a UID claimed in a plugin request.
 */
internal class PluginSandboxNetworkChannel internal constructor(
    private val generation: Long,
    private val callerUid: Int,
    private val fetch: (String, String) -> PluginSandboxNetworkExchange.Result,
    private val retire: () -> Unit
) : Binder(), AutoCloseable {
    constructor(generation: Long, callerUid: Int, exchange: PluginSandboxNetworkExchange) :
        this(generation, callerUid, exchange::execute, exchange::close)

    private var lastId = 0L
    private var closed = false

    init {
        require(generation > 0 && callerUid >= 0)
    }

    @Synchronized
    private fun admit(request: PluginSandboxNetworkWire.Request): Boolean {
        if (closed || request.generation != generation || request.id <= lastId) return false
        lastId = request.id
        return true
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code != PluginSandboxNetworkWire.TRANSACT_FETCH) return super.onTransact(code, data, reply, flags)
        if (reply == null || flags and IBinder.FLAG_ONEWAY != 0 || Binder.getCallingUid() != callerUid) return false
        val request = try {
            PluginSandboxNetworkWire.readRequest(data)
        } catch (_: RuntimeException) {
            return false
        }
        if (!admit(request)) return false
        val result = try {
            fetch(request.method, request.url)
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null
        }
        return synchronized(this) {
            if (closed) return@synchronized false
            try {
                PluginSandboxNetworkWire.writeResult(reply, request, result)
                true
            } catch (_: RuntimeException) {
                false
            }
        }
    }

    override fun close() {
        val shouldRetire = synchronized(this) {
            if (closed) {
                false
            } else {
                closed = true
                true
            }
        }
        if (shouldRetire) retire()
    }
}

/** Isolated-side synchronous client; serialized calls prevent request ID reordering. */
internal class PluginSandboxNetworkClient(
    private val remote: IBinder,
    private val generation: Long
) {
    private var nextId = 1L

    @Synchronized
    @Throws(IOException::class)
    fun fetch(method: String, url: String): PluginSandboxNetworkExchange.Result {
        if (nextId == Long.MAX_VALUE) throw IOException("Plugin network session exhausted")
        val request = PluginSandboxNetworkWire.Request(generation, nextId++, method, url)
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            PluginSandboxNetworkWire.writeRequest(data, request)
            if (!remote.transact(PluginSandboxNetworkWire.TRANSACT_FETCH, data, reply, 0)) {
                throw IOException("Plugin network exchange unavailable")
            }
            reply.setDataPosition(0)
            return PluginSandboxNetworkWire.readResult(reply, request)
        } catch (_: android.os.RemoteException) {
            throw IOException("Plugin network session disconnected")
        } catch (_: RuntimeException) {
            throw IOException("Invalid plugin network exchange")
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}
