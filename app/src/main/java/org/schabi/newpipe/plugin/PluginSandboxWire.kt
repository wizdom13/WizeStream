/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.os.Parcel
import java.net.URI

/** Explicit primitive-only IPC; never unmarshal plugin-supplied Serializable or Parcelable objects. */
internal object PluginSandboxWire {
    const val DESCRIPTOR = "org.schabi.newpipe.plugin.sandbox.v1"
    const val VERSION = 1
    const val TRANSACT_QUERY = android.os.IBinder.FIRST_CALL_TRANSACTION
    const val SEARCH = 1
    const val STREAM = 2
    private const val MAX_FRAME_BYTES = 64 * 1024
    private const val MAX_ITEMS = 32
    private const val MAX_QUERY = 512
    private const val MAX_TITLE = 512
    private const val MAX_URL = 2048

    data class Request(val generation: Long, val id: Long, val operation: Int, val value: String)
    data class Stream(val url: String, val title: String, val duration: Long)
    data class Response(val generation: Long, val id: Long, val operation: Int, val streams: List<Stream>)

    fun writeRequest(parcel: Parcel, request: Request) {
        validateRequest(request)
        parcel.writeInterfaceToken(DESCRIPTOR)
        parcel.writeInt(VERSION)
        parcel.writeLong(request.generation)
        parcel.writeLong(request.id)
        parcel.writeInt(request.operation)
        parcel.writeString(request.value)
        checkFrame(parcel)
    }

    fun readRequest(parcel: Parcel): Request {
        checkFrame(parcel)
        parcel.enforceInterface(DESCRIPTOR)
        require(parcel.readInt() == VERSION)
        val request = Request(
            parcel.readLong(),
            parcel.readLong(),
            parcel.readInt(),
            requireNotNull(parcel.readString())
        )
        require(parcel.dataAvail() == 0)
        validateRequest(request)
        return request
    }

    fun writeResponse(parcel: Parcel, response: Response) {
        validateResponse(response)
        parcel.writeInt(VERSION)
        parcel.writeLong(response.generation)
        parcel.writeLong(response.id)
        parcel.writeInt(response.operation)
        parcel.writeInt(response.streams.size)
        response.streams.forEach { stream ->
            parcel.writeString(stream.url)
            parcel.writeString(stream.title)
            parcel.writeLong(stream.duration)
        }
        checkFrame(parcel)
    }

    fun readResponse(parcel: Parcel, expected: Request): Response {
        checkFrame(parcel)
        require(parcel.readInt() == VERSION)
        val generation = parcel.readLong()
        val id = parcel.readLong()
        val operation = parcel.readInt()
        // Do not allocate a list or trust any payload if the response belongs to retired work.
        require(generation == expected.generation && id == expected.id && operation == expected.operation)
        val count = parcel.readInt()
        require(count in 0..MAX_ITEMS)
        if (operation == STREAM) require(count <= 1)
        val streams = List(count) {
            Stream(requireNotNull(parcel.readString()), requireNotNull(parcel.readString()), parcel.readLong())
        }
        require(parcel.dataAvail() == 0)
        return Response(generation, id, operation, streams).also(::validateResponse)
    }

    private fun checkFrame(parcel: Parcel) {
        require(parcel.dataSize() in 1..MAX_FRAME_BYTES)
        require(!parcel.hasFileDescriptors())
    }

    private fun validateRequest(request: Request) {
        require(request.generation > 0 && request.id > 0)
        require(request.operation == SEARCH || request.operation == STREAM)
        if (request.operation == STREAM) {
            require(validUrl(request.value))
        } else {
            require(validText(request.value, MAX_QUERY))
        }
    }

    private fun validateResponse(response: Response) {
        require(response.generation > 0 && response.id > 0)
        require(response.operation == SEARCH || response.operation == STREAM)
        require(response.streams.size <= MAX_ITEMS)
        if (response.operation == STREAM) require(response.streams.size <= 1)
        response.streams.forEach { stream ->
            require(validUrl(stream.url))
            require(validText(stream.title, MAX_TITLE))
            require(stream.duration in -1..Long.MAX_VALUE / 1000)
        }
    }

    private fun validText(value: String, limit: Int): Boolean = value.length in 1..limit && value.isNotBlank() && value.none(Char::isISOControl)

    // This checks a data field, not network authorization. A separate host broker must
    // authorize each destination and redirect before actually accessing the network.
    private fun validUrl(value: String): Boolean {
        if (!validText(value, MAX_URL)) return false
        return runCatching {
            val uri = URI(value)
            uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
                (uri.port == -1 || uri.port in 1..65535)
        }.getOrDefault(false)
    }
}
