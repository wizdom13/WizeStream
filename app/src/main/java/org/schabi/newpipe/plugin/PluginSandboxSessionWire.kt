/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.os.IBinder
import android.os.Parcel

/** Host-only setup, separate from the descriptor-free extractor query protocol. */
internal object PluginSandboxSessionWire {
    const val TRANSACT_IDENTIFY = IBinder.FIRST_CALL_TRANSACTION + 2
    const val TRANSACT_PREPARE = IBinder.FIRST_CALL_TRANSACTION + 3
    private const val DESCRIPTOR = "org.schabi.newpipe.plugin.sandbox.session.v1"
    private const val VERSION = 1
    private const val MAX_MANIFEST = 64 * 1024
    private const val MAX_FRAME = 144 * 1024

    data class Prepare(val generation: Long, val serviceId: Int, val manifest: String, val broker: IBinder)

    fun writeIdentify(parcel: Parcel) {
        parcel.writeInterfaceToken(DESCRIPTOR)
        parcel.writeInt(VERSION)
    }

    fun readIdentify(parcel: Parcel) {
        checkFrame(parcel)
        parcel.enforceInterface(DESCRIPTOR)
        require(parcel.readInt() == VERSION && parcel.dataAvail() == 0)
    }

    fun writeIdentity(parcel: Parcel, uid: Int) {
        parcel.writeInt(VERSION)
        parcel.writeInt(uid)
    }

    fun readIdentity(parcel: Parcel): Int {
        require(parcel.dataSize() == 8 && !parcel.hasFileDescriptors())
        require(parcel.readInt() == VERSION)
        return parcel.readInt().also { require(it > 0 && parcel.dataAvail() == 0) }
    }

    fun writePrepare(parcel: Parcel, request: Prepare) {
        validate(request)
        parcel.writeInterfaceToken(DESCRIPTOR)
        parcel.writeInt(VERSION)
        parcel.writeLong(request.generation)
        parcel.writeInt(request.serviceId)
        parcel.writeString(request.manifest)
        parcel.writeStrongBinder(request.broker)
        checkFrame(parcel)
    }

    fun readPrepare(parcel: Parcel): Prepare {
        checkFrame(parcel)
        parcel.enforceInterface(DESCRIPTOR)
        require(parcel.readInt() == VERSION)
        val request = Prepare(
            parcel.readLong(),
            parcel.readInt(),
            requireNotNull(parcel.readString()),
            requireNotNull(parcel.readStrongBinder())
        )
        require(parcel.dataAvail() == 0)
        validate(request)
        return request
    }

    private fun validate(request: Prepare) {
        require(request.generation > 0)
        require(request.serviceId >= org.schabi.newpipe.extractor.ServiceList.FIRST_DYNAMIC_PLUGIN_ID)
        require(request.manifest.length in 1..MAX_MANIFEST)
    }

    private fun checkFrame(parcel: Parcel) {
        require(parcel.dataSize() in 1..MAX_FRAME && !parcel.hasFileDescriptors())
    }
}
