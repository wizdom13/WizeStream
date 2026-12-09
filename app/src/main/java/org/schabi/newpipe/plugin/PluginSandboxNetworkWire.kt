/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.os.IBinder
import android.os.Parcel
import java.io.IOException

/** Only primitive request fields and bounded response bytes cross this private capability. */
internal object PluginSandboxNetworkWire {
    const val TRANSACT_FETCH = IBinder.FIRST_CALL_TRANSACTION
    const val DESCRIPTOR = "org.schabi.newpipe.plugin.sandbox.network.v1"
    private const val VERSION = 1
    private const val MAX_REQUEST_BYTES = 24 * 1024
    private const val MAX_REPLY_BYTES = PluginSandboxNetworkExchange.MAX_BODY_BYTES + 128

    data class Request(val generation: Long, val id: Long, val method: String, val url: String)

    fun writeRequest(parcel: Parcel, request: Request) {
        validate(request)
        parcel.writeInterfaceToken(DESCRIPTOR)
        parcel.writeInt(VERSION)
        parcel.writeLong(request.generation)
        parcel.writeLong(request.id)
        parcel.writeString(request.method)
        parcel.writeString(request.url)
        checkFrame(parcel, MAX_REQUEST_BYTES)
    }

    fun readRequest(parcel: Parcel): Request {
        checkFrame(parcel, MAX_REQUEST_BYTES)
        parcel.enforceInterface(DESCRIPTOR)
        require(parcel.readInt() == VERSION)
        val request = Request(
            parcel.readLong(),
            parcel.readLong(),
            requireNotNull(parcel.readString()),
            requireNotNull(parcel.readString())
        )
        require(parcel.dataAvail() == 0)
        validate(request)
        return request
    }

    fun writeResult(parcel: Parcel, request: Request, result: PluginSandboxNetworkExchange.Result?) {
        parcel.writeInt(VERSION)
        parcel.writeLong(request.generation)
        parcel.writeLong(request.id)
        if (result == null) {
            parcel.writeInt(0)
        } else {
            require(result.status in 100..599)
            require(result.body.size <= PluginSandboxNetworkExchange.MAX_BODY_BYTES)
            parcel.writeInt(result.status)
            parcel.writeInt(result.body.size)
            parcel.writeByteArray(result.body)
        }
        checkFrame(parcel, MAX_REPLY_BYTES)
    }

    fun readResult(parcel: Parcel, request: Request): PluginSandboxNetworkExchange.Result {
        checkFrame(parcel, MAX_REPLY_BYTES)
        require(parcel.readInt() == VERSION)
        require(parcel.readLong() == request.generation && parcel.readLong() == request.id)
        val status = parcel.readInt()
        if (status == 0) {
            require(parcel.dataAvail() == 0)
            throw IOException("Plugin network exchange denied or unavailable")
        }
        require(status in 100..599)
        val length = parcel.readInt()
        require(length in 0..PluginSandboxNetworkExchange.MAX_BODY_BYTES)
        val bytes = ByteArray(length)
        parcel.readByteArray(bytes)
        require(parcel.dataAvail() == 0)
        return PluginSandboxNetworkExchange.Result(status, bytes)
    }

    private fun validate(request: Request) {
        require(request.generation > 0 && request.id > 0)
        require(request.method == "GET" || request.method == "HEAD")
        require(request.url.length in 1..8192 && request.url.none(Char::isISOControl))
    }

    private fun checkFrame(parcel: Parcel, limit: Int) {
        require(parcel.dataSize() in 1..limit && !parcel.hasFileDescriptors())
    }
}
