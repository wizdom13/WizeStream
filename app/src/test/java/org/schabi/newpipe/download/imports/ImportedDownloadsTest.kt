/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download.imports

import android.app.Application
import android.content.ContentResolver
import android.content.res.AssetFileDescriptor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.eq
import org.mockito.ArgumentMatchers.isNull
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ImportedDownloadsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val tree = DocumentsContract.buildTreeDocumentUri("downloads.test", "folder")
    private val owner by lazy { ProfileManager.getActiveProfileId(app) }

    @After
    fun clean() {
        ImportedDownloads.forgetProfile(app, owner)
    }

    private fun entry(id: String, root: Uri = tree) = ImportedFile(
        DocumentsContract.buildDocumentUriUsingTree(root, id),
        "file.mp4",
        "video/mp4",
        4,
        100
    )

    @Test
    fun scansDirectReadableAudioAndVideoWithDuplicatesAndSkips() {
        val signal = CancellationSignal()
        val resolver = mock(ContentResolver::class.java)
        val cursor = MatrixCursor(
            arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
        )
        cursor.addRow(arrayOf("one", "song.mp3", "application/octet-stream", "4"))
        cursor.addRow(arrayOf("one", "song.mp3", "audio/mpeg", "4"))
        cursor.addRow(arrayOf("two", "movie.mp4", "video/mp4", "9"))
        cursor.addRow(arrayOf("folder", "dir", Document.MIME_TYPE_DIR, "0"))
        cursor.addRow(arrayOf("bad", "empty.mp4", "video/mp4", "0"))
        cursor.addRow(arrayOf("missing", "no.mp4", "video/mp4", "5"))
        cursor.addRow(arrayOf("cover", "image.jpg", "image/jpeg", "5"))
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, "folder")
        doReturn(cursor).`when`(resolver).query(eq(children), any(), isNull(), isNull(), isNull(), eq(signal))
        val file = File(app.cacheDir, "music.mp3").apply { writeText("data") }
        val descriptor = AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, 4)
        doReturn(descriptor).`when`(resolver).openAssetFileDescriptor(entry("one").uri, "r", signal)
        val preview = DownloadFolderScan.scan(resolver, tree, setOf(entry("two").key), signal)
        assertTrue(cursor.isClosed)
        assertEquals("song.mp3", preview.files.single().name)
        assertTrue(preview.files.single().mime.startsWith("audio/"))
        assertEquals(2, preview.duplicates)
        assertEquals(4, preview.skipped)
        assertTrue(ImportedDownloads.read(app, owner).isEmpty())
        assertEquals(1, ImportedDownloads.add(app, owner, preview.files, emptySet()))
        val reloaded = ImportedDownloads.load(app, owner, emptyList()).single()
        assertEquals('a', reloaded.kind)
        assertEquals(entry("one").uri, reloaded.storage.uri)
        ImportedDownloads.remove(app, reloaded)
        assertTrue(ImportedDownloads.read(app, owner).isEmpty())
        assertEquals("data", file.readText())
    }

    @Suppress("DEPRECATION")
    @Test
    fun externalStorageDocumentMatchesAnExistingDirectDownload() {
        val authority = "com.android.externalstorage.documents"
        val folder = DocumentsContract.buildTreeDocumentUri(authority, "primary:Movies")
        val document = DocumentsContract.buildDocumentUriUsingTree(folder, "primary:Movies/file.mp4")
        val path = File(android.os.Environment.getExternalStorageDirectory(), "Movies/file.mp4")
        assertEquals(ImportedDownloads.identity(Uri.fromFile(path)), ImportedDownloads.identity(document))
    }

    @Test
    fun cancelledScansAndMislabeledDirectoriesNeverProduceEntries() {
        val signal = CancellationSignal().apply { cancel() }
        assertThrows(OperationCanceledException::class.java) {
            DownloadFolderScan.scan(app.contentResolver, tree, emptySet(), signal)
        }
        assertNull(DownloadFolderScan.mediaType("folder.mp4", Document.MIME_TYPE_DIR))
        assertNull(DownloadFolderScan.mediaType("note.txt", "text/plain"))
        assertEquals("audio/ogg", DownloadFolderScan.mediaType("no-extension", "audio/ogg"))
    }

    @Test
    fun stableIdsKeepEqualNamesAndMergeOverlappingGrantsWithoutTouchingFiles() {
        val first = entry("one")
        val second = entry("two")
        val nested = entry("one", DocumentsContract.buildTreeDocumentUri("downloads.test", "nested"))
        assertEquals(2, ImportedDownloads.add(app, owner, listOf(first, second), emptySet()))
        assertEquals(0, ImportedDownloads.add(app, owner, listOf(nested, second), emptySet()))
        val imported = ImportedDownloads.load(app, owner, emptyList())
        assertEquals(2, imported.size)
        val item = imported.first()
        assertEquals(nested.uri, item.storage.uri)
        assertEquals('v', item.kind)
        assertTrue(item.source.isEmpty())
        assertFalse(item.delete())
        assertFalse(item.storage.delete())
        assertEquals(1, ImportedDownloads.load(app, owner, listOf(item)).size)
        ImportedDownloads.remove(app, item)
        assertEquals(listOf(second), ImportedDownloads.read(app, owner))
        ImportedDownloads.forgetProfile(app, owner)
        assertTrue(ImportedDownloads.read(app, owner).isEmpty())
    }

    @Test
    fun changedProfileAndOwnedDownloadsCannotBeImported() {
        val active = owner
        val file = entry("owned")
        assertEquals(0, ImportedDownloads.add(app, active, listOf(file), setOf(file.key)))
        val other = requireNotNull(ProfileManager.createProfile(app, "Another profile"))
        assertTrue(ProfileManager.setActiveProfile(app, other.id))
        assertThrows(IllegalStateException::class.java) {
            ImportedDownloads.add(app, active, listOf(file), emptySet())
        }
        assertTrue(ImportedDownloads.read(app, other.id).isEmpty())
        assertTrue(ImportedDownloads.read(app, active).isEmpty())
    }
}
