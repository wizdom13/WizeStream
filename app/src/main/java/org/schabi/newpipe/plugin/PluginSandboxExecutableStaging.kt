/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.Context
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * Host-side staging for a future executable transport. Only the trusted host may
 * supply the expected digest and length from a verified package. No code is loaded here.
 */
internal object PluginSandboxExecutableStaging {
    // Match the provisional raw DEX input limit until both sides are integrated.
    private const val MAX_BYTES = 8 * 1024 * 1024
    private const val MIN_BYTES = 112

    /**
     * The caller owns the input and must perform this on a worker with a bounded source.
     * On success the caller owns a read-only descriptor to an unlinked private file.
     */
    fun stage(
        context: Context,
        input: InputStream,
        expectedLength: Int,
        expectedSha256: ByteArray
    ): ParcelFileDescriptor {
        require(expectedLength in MIN_BYTES..MAX_BYTES)
        require(expectedSha256.size == 32)
        val expected = expectedSha256.copyOf()
        val digest = MessageDigest.getInstance("SHA-256")
        val file = File.createTempFile("plugin-executable-", ".dex", context.cacheDir)
        try {
            FileOutputStream(file).use { output ->
                val buffer = ByteArray(8192)
                var remaining = expectedLength
                while (remaining > 0) {
                    val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                    require(count >= 0) { "Truncated executable" }
                    if (count == 0) {
                        val next = input.read()
                        require(next >= 0) { "Truncated executable" }
                        buffer[0] = next.toByte()
                        output.write(buffer, 0, 1)
                        digest.update(buffer, 0, 1)
                        remaining--
                    } else {
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        remaining -= count
                    }
                }
                require(input.read() == -1) { "Unexpected trailing executable data" }
                require(MessageDigest.isEqual(expected, digest.digest())) { "Executable digest mismatch" }
            }
            // Close the writer before opening the reader. Remove the pathname before
            // transferring ownership so no staged executable remains available by path.
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            try {
                if (!file.delete()) throw IOException("Could not remove staged executable pathname")
                return descriptor
            } catch (failure: Throwable) {
                try {
                    descriptor.close()
                } catch (closeFailure: Throwable) {
                    failure.addSuppressed(closeFailure)
                }
                throw failure
            }
        } finally {
            if (file.exists()) file.delete()
        }
    }
}
