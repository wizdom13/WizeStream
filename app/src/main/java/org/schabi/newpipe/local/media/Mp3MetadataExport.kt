/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import androidx.annotation.WorkerThread
import java.security.DigestOutputStream
import java.security.MessageDigest
import org.schabi.newpipe.download.OfflinePlaybackMetadata

/** Only opens the original read-only and a distinct, newly created empty document read/write. */
internal object Mp3MetadataExport {
    @WorkerThread
    fun saveCopy(
        context: Context,
        source: Uri,
        destination: Uri,
        expectedIdentity: String,
        changes: Mp3MetadataCopy.Changes,
        checkActive: () -> Unit
    ) {
        require(source != destination && expectedIdentity.isNotBlank())
        require(OfflinePlaybackMetadata.identity(context, source.toString())?.signature == expectedIdentity) {
            "Original file has changed"
        }
        val resolver = context.contentResolver
        requireNotNull(resolver.openFileDescriptor(source, "r")).use { original ->
            val before = Os.fstat(original.fileDescriptor)
            require(OsConstants.S_ISREG(before.st_mode) && before.st_size > 0)
            val expected = MessageDigest.getInstance("SHA-256")
            checkActive()
            // Do not request a truncating mode, even for a document created by the picker.
            requireNotNull(resolver.openFileDescriptor(destination, "rw")).use { target ->
                val selected = Os.fstat(target.fileDescriptor)
                require(OsConstants.S_ISREG(selected.st_mode) && selected.st_size == 0L)
                require(selected.st_dev != before.st_dev || selected.st_ino != before.st_ino) {
                    "Destination is the original file"
                }
                ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(original.fileDescriptor)).use { input ->
                    input.channel.position(0)
                    ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(target.fileDescriptor)).use { output ->
                        output.channel.position(0)
                        val digestOutput = DigestOutputStream(output, expected)
                        Mp3MetadataCopy.rewrite(input, digestOutput, changes, checkActive)
                        digestOutput.flush()
                        output.fd.sync()
                    }
                }
            }
            // A document provider may commit on close. Verify a fresh read of the saved document.
            checkActive()
            val actual = MessageDigest.getInstance("SHA-256")
            ParcelFileDescriptor.AutoCloseInputStream(
                requireNotNull(resolver.openFileDescriptor(destination, "r"))
            ).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    checkActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(count > 0)
                    actual.update(buffer, 0, count)
                }
            }
            require(MessageDigest.isEqual(expected.digest(), actual.digest())) {
                "Edited copy could not be verified"
            }
            checkActive()
            val after = Os.fstat(original.fileDescriptor)
            require(before.st_size == after.st_size && before.st_mtime == after.st_mtime)
            require(OfflinePlaybackMetadata.identity(context, source.toString())?.signature == expectedIdentity) {
                "Original file has changed"
            }
        }
    }
}
