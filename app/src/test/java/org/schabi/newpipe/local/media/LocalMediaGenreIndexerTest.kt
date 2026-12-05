/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMediaGenreIndexerTest {
    @Test
    fun fillsMissingGenresWithoutReplacingKnownMediaStoreValues() {
        val existing = item(1, setOf("Rock"))
        val missing = item(2)
        val reads = mutableListOf<Long>()
        val result = requireNotNull(
            LocalMediaGenreIndexer.enrich(listOf(existing, missing), { false }) {
                reads += it.mediaStoreId
                setOf("Jazz")
            }
        )
        assertSame(existing, result[0])
        assertEquals(setOf("Jazz"), result[1].genres)
        assertEquals(listOf(2L), reads)
        val groups = LocalMediaAudioIndex.groups(result, LocalMediaAudioCategory.GENRES, "Unknown", "Unknown", "Unknown")
        assertEquals(setOf("Rock", "Jazz"), groups.map { it.title }.toSet())
    }

    @Test
    fun cancellationDiscardsPartialResultsWithoutOpeningMoreFiles() {
        var reads = 0
        assertNull(
            LocalMediaGenreIndexer.enrich(listOf(item(1), item(2)), { reads > 0 }) {
                reads++
                setOf("Jazz")
            }
        )
        assertEquals(1, reads)
    }

    @Test
    fun parsesBoundedGenreTagsWithoutBreakingSlashNames() {
        assertEquals(setOf("R&B/Soul", "Jazz"), LocalMediaGenreIndexer.parse(" R&B/Soul ;Jazz;Jazz; <unknown>"))
        assertTrue(LocalMediaGenreIndexer.parse(null).isEmpty())
        assertEquals(16, LocalMediaGenreIndexer.parse((1..30).joinToString(";") { "Genre $it" }).size)
        assertEquals(256, LocalMediaGenreIndexer.parse("A".repeat(1000)).single().length)
    }

    private fun item(id: Long, genres: Set<String> = emptySet()) = LocalMediaItem(
        mediaStoreId = id,
        contentUri = "content://audio/$id",
        title = "Track $id",
        artist = "",
        album = "",
        folder = "Music",
        mimeType = "audio/flac",
        durationSeconds = 10,
        addedAtSeconds = id,
        isVideo = false,
        genres = genres
    )
}
