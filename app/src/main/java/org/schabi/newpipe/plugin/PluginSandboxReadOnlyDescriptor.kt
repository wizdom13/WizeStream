/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import java.io.InputStream

/**
 * Ownership boundary for a future dedicated executable-input transaction.
 * The host must supply a private staging file and its independently verified digest.
 * This checks descriptor metadata, not file contents or publisher authenticity.
 */
internal object PluginSandboxReadOnlyDescriptor {
    /**
     * Consumes and closes the descriptor on success or failure. The callback must not
     * retain the stream. A separate bounded reader must authenticate the actual bytes.
     */
    fun <T> consume(
        descriptor: ParcelFileDescriptor,
        expectedLength: Int,
        read: (InputStream) -> T
    ): T = ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
        require(expectedLength > 0)
        // Public descriptor access-mode inspection is available from Android 11.
        // Older platforms must not accept an executable without this validation.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            throw UnsupportedOperationException("Executable descriptor validation requires Android 11")
        }
        val fd = descriptor.fileDescriptor
        val flags = Os.fcntlInt(fd, OsConstants.F_GETFL, 0)
        require(flags and OsConstants.O_ACCMODE == OsConstants.O_RDONLY) {
            "Executable descriptor must be read-only"
        }
        val stat = Os.fstat(fd)
        require(OsConstants.S_ISREG(stat.st_mode)) { "Executable descriptor must be a regular file" }
        require(stat.st_size == expectedLength.toLong()) { "Executable descriptor length mismatch" }
        require(Os.lseek(fd, 0L, OsConstants.SEEK_CUR) == 0L) { "Executable descriptor must start at zero" }
        read(input)
    }
}
