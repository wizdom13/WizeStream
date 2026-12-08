/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import java.nio.ByteBuffer

/**
 * Separate executable-input frame for a future isolated Binder transaction.
 * The ordinary query protocol remains descriptor-free. No service dispatch or
 * execution is enabled by this codec.
 */
internal object PluginSandboxExecutableWire {
    const val TRANSACT_EXECUTABLE = IBinder.FIRST_CALL_TRANSACTION + 1
    private const val DESCRIPTOR = "org.schabi.newpipe.plugin.sandbox.executable.v1"
    private const val VERSION = 1
    private const val MAX_FRAME_BYTES = 4096
    private const val DIGEST_BYTES = 32
    private const val MIN_DEX_BYTES = 112

    data class VerifiedInput(val generation: Long, val id: Long, val bytes: ByteBuffer)

    /** The sender retains ownership and must close its descriptor after transport. */
    fun write(
        parcel: Parcel,
        generation: Long,
        id: Long,
        length: Int,
        sha256: ByteArray,
        descriptor: ParcelFileDescriptor
    ) {
        require(parcel.dataSize() == 0 && parcel.dataPosition() == 0)
        validate(generation, id, length, sha256)
        parcel.writeInterfaceToken(DESCRIPTOR)
        parcel.writeInt(VERSION)
        parcel.writeLong(generation)
        parcel.writeLong(id)
        parcel.writeInt(length)
        parcel.writeByteArray(sha256)
        descriptor.writeToParcel(parcel, 0)
        require(parcel.dataSize() in 1..MAX_FRAME_BYTES && parcel.hasFileDescriptors())
    }

    /**
     * The caller must recycle the incoming Parcel. Receiver-owned descriptors are
     * consumed by the read-only validator, including on malformed trailing data.
     * A future dispatcher must enforce session ownership and transport deadlines.
     */
    fun readAndVerify(parcel: Parcel): VerifiedInput {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            throw UnsupportedOperationException("Executable transport requires Android 11")
        }
        require(parcel.dataSize() in 1..MAX_FRAME_BYTES && parcel.hasFileDescriptors())
        parcel.enforceInterface(DESCRIPTOR)
        require(parcel.readInt() == VERSION)
        val generation = parcel.readLong()
        val id = parcel.readLong()
        val length = parcel.readInt()
        val digest = ByteArray(DIGEST_BYTES)
        parcel.readByteArray(digest)
        validate(generation, id, length, digest)
        val descriptor = ParcelFileDescriptor.CREATOR.createFromParcel(parcel)
        val bytes = PluginSandboxReadOnlyDescriptor.consume(descriptor, length) { input ->
            require(parcel.dataAvail() == 0)
            PluginSandboxDexInput.read(input, length, digest)
        }
        return VerifiedInput(generation, id, bytes)
    }

    private fun validate(generation: Long, id: Long, length: Int, digest: ByteArray) {
        require(generation > 0 && id > 0)
        require(length in MIN_DEX_BYTES..PluginSandboxDexInput.MAX_BYTES)
        require(digest.size == DIGEST_BYTES)
    }
}
