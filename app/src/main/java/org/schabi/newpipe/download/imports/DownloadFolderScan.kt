/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download.imports

import android.content.ContentResolver
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
import org.schabi.newpipe.local.media.LocalMediaDocumentBrowser

internal data class ImportPreview(val files: List<ImportedFile>, val duplicates: Int, val skipped: Int)

internal object DownloadFolderScan {
    private val columns = arrayOf(
        Document.COLUMN_DOCUMENT_ID,
        Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE,
        Document.COLUMN_LAST_MODIFIED
    )

    fun scan(
        resolver: ContentResolver,
        tree: Uri,
        known: Set<String>,
        signal: CancellationSignal
    ): ImportPreview {
        require(tree.scheme == ContentResolver.SCHEME_CONTENT)
        signal.throwIfCanceled()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val seen = known.toMutableSet()
        val files = mutableListOf<ImportedFile>()
        var duplicates = 0
        var skipped = 0
        // Only query direct children of the folder the user selected. No recursive or device scan.
        checkNotNull(resolver.query(children, columns, null, null, null, signal)).use { cursor ->
            val indices = columns.map { cursor.getColumnIndex(it) }
            fun text(index: Int) = indices[index].takeIf { it >= 0 }?.let(cursor::getString).orEmpty()
            while (cursor.moveToNext()) {
                signal.throwIfCanceled()
                val name = text(1)
                val mime = mediaType(name, text(2))
                val size = text(3).toLongOrNull() ?: -1L
                val id = text(0)
                if (id.isBlank() || name.isBlank() || mime == null || size == 0L) {
                    skipped++
                    continue
                }
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                val key = ImportedDownloads.identity(uri)
                if (key in seen) {
                    duplicates++
                    continue
                }
                if (!readable(resolver, uri, signal)) {
                    skipped++
                    continue
                }
                seen.add(key)
                files.add(ImportedFile(uri, name, mime, size, text(4).toLongOrNull() ?: System.currentTimeMillis()))
            }
        }
        return ImportPreview(files.sortedBy { it.name.lowercase() }, duplicates, skipped)
    }

    internal fun mediaType(name: String, type: String): String? {
        val mime = type.lowercase()
        if (mime.startsWith("video/") || mime.startsWith("audio/")) return mime
        if (mime.isNotEmpty() && mime != "application/octet-stream") return null
        val extension = name.substringAfterLast('.', "").lowercase()
        val resolved = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: LocalMediaDocumentBrowser.mimeTypeForName(name)
        return resolved.takeIf { it.startsWith("audio/") || it.startsWith("video/") }
    }

    private fun readable(resolver: ContentResolver, uri: Uri, signal: CancellationSignal): Boolean = try {
        resolver.openAssetFileDescriptor(uri, "r", signal)?.use { it.length != 0L } == true
    } catch (_: java.io.IOException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
