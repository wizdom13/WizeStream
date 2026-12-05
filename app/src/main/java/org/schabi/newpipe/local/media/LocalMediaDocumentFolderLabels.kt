/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import android.net.Uri
import android.provider.DocumentsContract
import java.util.Locale

/** Display-only qualification of saved document roots; never change their persisted URI or name. */
internal object LocalMediaDocumentFolderLabels {
    fun labels(
        entries: List<LocalMediaDocumentEntry>,
        enabled: Boolean
    ): Map<String, String> {
        if (!enabled) return emptyMap()
        return entries.filter { it.isRoot && it.isDirectory }
            .groupBy { it.name.lowercase(Locale.ROOT) }
            .values.filter { it.size > 1 }
            .flatMap { duplicates ->
                val ordered = duplicates.sortedBy { it.location.rootUri }
                val candidates = ordered.associateWith { rootQualifier(it.location.rootUri) }
                val counts = candidates.values.groupingBy { it.lowercase(Locale.ROOT) }.eachCount()
                ordered.mapIndexed { index, entry ->
                    val candidate = candidates.getValue(entry)
                    val qualifier = if (counts.getValue(candidate.lowercase(Locale.ROOT)) > 1) {
                        "$candidate · ${index + 1}"
                    } else {
                        candidate
                    }
                    entry.contentUri to "${entry.name} ($qualifier)"
                }
            }.toMap()
    }

    private fun rootQualifier(rootUri: String): String {
        val uri = Uri.parse(rootUri)
        val authority = uri.authority.orEmpty()
        // Only the platform external-storage provider defines these IDs as volume:path.
        // Other providers may use opaque identifiers; don't display them as filesystem paths.
        if (authority == "com.android.externalstorage.documents") {
            val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            if (documentId != null && ':' in documentId) {
                val volume = documentId.substringBefore(':')
                val path = documentId.substringAfter(':').trimEnd('/')
                val parent = path.substringBeforeLast('/', "")
                return listOf(volume, parent).filter(String::isNotBlank).joinToString(":")
                    .ifBlank { authority }
            }
        }
        return authority.ifBlank { "SAF" }
    }
}
