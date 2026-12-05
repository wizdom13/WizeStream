/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.WorkerThread

/** Index only small text tags; never decode or retain embedded artwork for library filtering. */
internal object LocalMediaGenreIndexer {
    @WorkerThread
    fun read(context: Context, uri: String): Set<String> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.parse(uri))
            parse(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE))
        } catch (_: Exception) {
            emptySet()
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun parse(value: String?): Set<String> = value.orEmpty().take(4096)
        .split(';', '\u0000')
        .asSequence()
        .map { it.trim().take(256) }
        .filter { it.isNotBlank() && !it.equals("<unknown>", ignoreCase = true) }
        .distinct()
        .take(16)
        .toCollection(linkedSetOf())

    fun enrich(
        items: List<LocalMediaItem>,
        cancelled: () -> Boolean,
        readGenre: (LocalMediaItem) -> Set<String>
    ): List<LocalMediaItem>? {
        val result = ArrayList<LocalMediaItem>(items.size)
        for (item in items) {
            if (cancelled()) return null
            result += if (item.genres.isEmpty()) item.copy(genres = readGenre(item)) else item
        }
        return result.takeUnless { cancelled() }
    }
}
