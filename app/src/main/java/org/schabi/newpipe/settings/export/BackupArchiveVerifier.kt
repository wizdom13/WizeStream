/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipOutputStream

/** Verifies the final compressed bytes after the destination has been closed and reopened. */
internal object BackupArchiveVerifier {
    @Throws(IOException::class)
    fun writeAndVerify(
        openOutput: () -> OutputStream,
        openInput: () -> InputStream,
        writeArchive: (ZipOutputStream) -> Unit
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        var bytesWritten = 0L
        val output = openOutput()
        val tracking = object : OutputStream() {
            override fun write(value: Int) {
                output.write(value)
                digest.update(value.toByte())
                bytesWritten++
            }

            override fun write(buffer: ByteArray, offset: Int, length: Int) {
                output.write(buffer, offset, length)
                digest.update(buffer, offset, length)
                bytesWritten += length
            }

            override fun flush() = output.flush()

            override fun close() = output.close()
        }
        ZipOutputStream(tracking.buffered()).use(writeArchive)
        val expected = digest.digest()
        val actual = MessageDigest.getInstance("SHA-256")
        openInput().use { input ->
            var remaining = bytesWritten
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (remaining > 0) {
                val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                if (count <= 0) throw IOException("Backup verification failed: incomplete destination")
                actual.update(buffer, 0, count)
                remaining -= count
            }
            if (bytesWritten == 0L || input.read() != -1 || !MessageDigest.isEqual(expected, actual.digest())) {
                throw IOException("Backup verification failed: destination differs from the exported archive")
            }
        }
    }
}
