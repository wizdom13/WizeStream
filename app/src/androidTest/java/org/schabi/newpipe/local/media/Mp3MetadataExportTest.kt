/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import android.content.Context
import android.net.Uri
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Test
import org.schabi.newpipe.download.OfflinePlaybackMetadata

class Mp3MetadataExportTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audio = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0x64) +
        ByteArray(300) { it.toByte() }
    private val changes = Mp3MetadataCopy.Changes("Edited title", "", "", "Jazz")

    @Test
    fun savedCopyMatchesExpectedBytesAndOriginalRemainsUnchanged() = withFiles { source, destination ->
        val expected = ByteArrayOutputStream().apply {
            Mp3MetadataCopy.rewrite(audio.inputStream(), this, changes)
        }.toByteArray()

        export(source, destination)

        assertArrayEquals(expected, destination.readBytes())
        assertArrayEquals(audio, source.readBytes())
    }

    @Test
    fun existingDestinationIsNotOverwritten() = withFiles { source, destination ->
        val existing = byteArrayOf(1, 2, 3)
        destination.writeBytes(existing)
        assertTrue(runCatching { export(source, destination) }.exceptionOrNull() is IllegalArgumentException)
        assertArrayEquals(existing, destination.readBytes())
        assertArrayEquals(audio, source.readBytes())
    }

    @Test
    fun alternatePathToOriginalIsNotOverwritten() = withFiles { source, _ ->
        val alias = File(source.parentFile, "./source.mp3")
        assertTrue(Uri.fromFile(source) != Uri.fromFile(alias))
        assertEquals(source.canonicalFile, alias.canonicalFile)

        assertTrue(runCatching { export(source, alias) }.exceptionOrNull() is IllegalArgumentException)
        assertArrayEquals(audio, alias.readBytes())
        assertArrayEquals(audio, source.readBytes())
    }

    @Test
    fun hardLinkToOriginalIsNotOverwrittenWhenSupported() = withFiles { source, _ ->
        val alias = File(source.parentFile, "alias.mp3")
        try {
            Os.link(source.absolutePath, alias.absolutePath)
        } catch (error: ErrnoException) {
            if (error.errno != OsConstants.EACCES &&
                error.errno != OsConstants.EPERM &&
                error.errno != OsConstants.EOPNOTSUPP &&
                error.errno != OsConstants.ENOSYS
            ) {
                throw error
            }
            assumeNoException("Hard links are unavailable in this Android sandbox", error)
        }

        assertTrue(runCatching { export(source, alias) }.exceptionOrNull() is IllegalArgumentException)
        assertArrayEquals(audio, alias.readBytes())
        assertArrayEquals(audio, source.readBytes())
    }

    @Test
    fun staleSourceIdentityIsRejectedBeforeDestinationWrite() = withFiles { source, destination ->
        val originalIdentity = identity(source)
        source.appendBytes(byteArrayOf(7))
        val changed = source.readBytes()

        assertTrue(runCatching { export(source, destination, originalIdentity) }.isFailure)

        assertEquals(0L, destination.length())
        assertArrayEquals(changed, source.readBytes())
    }

    @Test
    fun cancelledExportDoesNotWriteToDestination() = withFiles { source, destination ->
        val result = runCatching {
            export(source, destination) { throw CancellationException("Cancelled") }
        }

        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(0L, destination.length())
        assertArrayEquals(audio, source.readBytes())
    }

    private fun identity(file: File): String = checkNotNull(
        OfflinePlaybackMetadata.identity(context, Uri.fromFile(file).toString())
    ).signature

    private fun export(
        source: File,
        destination: File,
        expectedIdentity: String = identity(source),
        checkActive: () -> Unit = {}
    ) {
        Mp3MetadataExport.saveCopy(
            context,
            Uri.fromFile(source),
            Uri.fromFile(destination),
            expectedIdentity,
            changes,
            checkActive
        )
    }

    private fun withFiles(test: (File, File) -> Unit) {
        val directory = File(context.cacheDir, "mp3-export-${UUID.randomUUID()}")
        check(directory.mkdir())
        try {
            val source = File(directory, "source.mp3").apply { writeBytes(audio) }
            val destination = File(directory, "destination.mp3")
            check(destination.createNewFile())
            test(source, destination)
        } finally {
            directory.deleteRecursively()
        }
    }
}
