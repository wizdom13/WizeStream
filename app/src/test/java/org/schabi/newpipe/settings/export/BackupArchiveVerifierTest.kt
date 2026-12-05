/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupArchiveVerifierTest {
    @Test
    fun completeArchiveIsReadBackAfterClosingTheDestination() {
        var closed = false
        val destination = object : ByteArrayOutputStream() {
            override fun close() {
                closed = true
                super.close()
            }
        }
        BackupArchiveVerifier.writeAndVerify(
            openOutput = { destination },
            openInput = {
                assertTrue(closed)
                ByteArrayInputStream(destination.toByteArray())
            }
        ) { archive ->
            archive.putNextEntry(ZipEntry("newpipe.db"))
            archive.write("database".toByteArray())
            archive.closeEntry()
        }
        ZipInputStream(ByteArrayInputStream(destination.toByteArray())).use { archive ->
            assertEquals("newpipe.db", archive.nextEntry.name)
            assertEquals("database", archive.readBytes().decodeToString())
        }
    }

    @Test
    fun emptyTruncatedCorruptedAndExtendedDestinationsFailVerification() {
        val transformations: List<(ByteArray) -> ByteArray> = listOf(
            { byteArrayOf() },
            { it.copyOf(it.size - 1) },
            { it.copyOf().apply { this[0] = (this[0].toInt() xor 1).toByte() } },
            { it + byteArrayOf(0) }
        )
        transformations.forEach { transform ->
            val destination = ByteArrayOutputStream()
            assertThrows(IOException::class.java) {
                BackupArchiveVerifier.writeAndVerify(
                    openOutput = { destination },
                    openInput = { ByteArrayInputStream(transform(destination.toByteArray())) }
                ) { archive ->
                    archive.putNextEntry(ZipEntry("newpipe.db"))
                    archive.write("database".toByteArray())
                    archive.closeEntry()
                }
            }
        }
    }

    @Test
    fun readbackErrorsAreNotReportedAsSuccess() {
        val destination = ByteArrayOutputStream()
        val error = assertThrows(IOException::class.java) {
            BackupArchiveVerifier.writeAndVerify(
                openOutput = { destination },
                openInput = { throw IOException("Destination unavailable") }
            ) { archive ->
                archive.putNextEntry(ZipEntry("newpipe.db"))
                archive.write("database".toByteArray())
            }
        }
        assertEquals("Destination unavailable", error.message)
    }
}
