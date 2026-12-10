/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.playlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

class LocalPlaylistFilteringTest {
    @Test
    fun contentChoicesIntersectWithWatchStatusWithoutLosingDuplicateOccurrences() {
        val duplicate = entry(1)
        val entries = listOf(
            duplicate,
            entry(2, type = StreamType.LIVE_STREAM, duration = -1),
            duplicate.copy(joinIndex = 2),
            entry(3, progress = 120_000),
            entry(4, progress = 590_000)
        )

        val unwatched = display(entries, "VIDEOS,UNWATCHED")
        assertEquals(listOf(0, 2), unwatched.map { it.joinIndex })
        assertSame(entries[0], unwatched[0])
        assertSame(entries[2], unwatched[1])
        assertEquals(listOf(2L), display(entries, "LIVE,UNWATCHED").map { it.streamId })
        assertEquals(listOf(3L), display(entries, "PARTIALLY_WATCHED").map { it.streamId })
        assertEquals(listOf(4L), display(entries, "WATCHED").map { it.streamId })
        assertEquals(listOf(3L, 4L), display(entries, "VIDEOS,PARTIALLY_WATCHED,WATCHED").map { it.streamId })
        assertEquals(entries, display(entries, ""))
        assertEquals(listOf(1L, 2L, 1L, 3L, 4L), entries.map { it.streamId })
    }

    @Test
    fun storedShortsUpcomingAndAudioMetadataAreUsed() {
        val entries = listOf(
            entry(1),
            entry(2).let { it.copy(streamEntity = it.streamEntity.copy(isShortFormContent = true)) },
            entry(3).let { it.copy(streamEntity = it.streamEntity.copy(upcomingStatus = true)) },
            entry(4, type = StreamType.AUDIO_STREAM)
        )
        assertEquals(listOf(1L), display(entries, "VIDEOS").map { it.streamId })
        assertEquals(listOf(2L), display(entries, "SHORTS").map { it.streamId })
        assertEquals(listOf(3L), display(entries, "UPCOMING").map { it.streamId })
        assertEquals(listOf(4L), display(entries, "AUDIO").map { it.streamId })
        assertEquals(listOf(1L, 2L), display(entries, "VIDEOS,SHORTS").map { it.streamId })
    }

    @Test
    fun searchNotesAndTemporarySortingComposeWithChipsAndLeaveSavedOrderIntact() {
        val entries = listOf(entry(1), entry(2, progress = 590_000), entry(3))
        val notes = mapOf(1L to "First lesson", 2L to "Watched lesson", 3L to "Second lesson")
        val displayed = LocalPlaylistFiltering.itemsForDisplay(
            entries,
            "UNWATCHED",
            " LESSON ",
            notes,
            LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER
        )
        assertEquals(listOf(3L, 1L), displayed.map { it.streamId })
        assertTrue(display(entries, "UNWATCHED", "Video 2").isEmpty())
        assertEquals(listOf(1L, 2L, 3L), entries.map { it.streamId })
        assertEquals(entries, display(entries, ""))
    }

    @Test
    fun quickFilterBypassRetainsSearchSortAndDuplicateOccurrences() {
        val source = listOf(entry(1), entry(2, progress = 590_000), entry(1).copy(joinIndex = 2), entry(3))
        val notes = mapOf(1L to "Lesson", 2L to "Lesson")
        val saved = "UNWATCHED"
        fun display(enabled: Boolean) = LocalPlaylistFiltering.itemsForDisplay(
            source,
            PlaylistQuickFilterControls.effectiveSelection(saved, enabled),
            "lesson",
            notes,
            LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER
        )
        assertEquals(listOf(2, 0), display(true).map { it.joinIndex })
        assertEquals(listOf(2, 1, 0), display(false).map { it.joinIndex })
        assertEquals(listOf(2, 0), display(true).map { it.joinIndex })
        assertEquals(listOf(1L, 2L, 1L, 3L), source.map { it.streamId })
    }

    @Test
    fun filteredSnapshotKeepsUnicodeSearchAndDuplicateOccurrences() {
        val first = entry(1).let { it.copy(streamEntity = it.streamEntity.copy(title = "ÄLTER")) }
        val duplicate = first.copy(joinIndex = 9)
        val second = entry(2)
        val source = mutableListOf(first, second, duplicate)
        val result = display(source, "", "  älter  ")
        source.clear()
        assertEquals(listOf(0, 9), result.map { it.joinIndex })
        assertSame(first, result[0])
        assertSame(duplicate, result[1])
    }

    @Test
    fun unfilteredFastPathStillReturnsAnIndependentOrderedSnapshot() {
        val first = entry(1)
        val duplicate = first.copy(joinIndex = 1)
        val source = mutableListOf(first, duplicate, entry(3))
        val displayed = LocalPlaylistFiltering.itemsForDisplay(
            source,
            "NONE,REMOVED_FILTER",
            "  ",
            emptyMap(),
            LocalPlaylistSortMode.PLAYLIST_ORDER
        )
        source.clear()
        assertEquals(3, displayed.size)
        assertSame(first, displayed[0])
        assertSame(duplicate, displayed[1])
    }

    @Test
    fun onlyRecognizedFiltersOrNonBlankSearchLimitTheDisplayedPlaylist() {
        assertFalse(LocalPlaylistFiltering.isActive(" ", "NONE,REMOVED_FILTER"))
        assertTrue(LocalPlaylistFiltering.isActive("", "LIVE"))
        assertTrue(LocalPlaylistFiltering.isActive("", "DOWNLOADED"))
        assertTrue(LocalPlaylistFiltering.isActive("Video", ""))
    }

    private fun display(entries: List<PlaylistStreamEntry>, filters: String, query: String = "") = LocalPlaylistFiltering.itemsForDisplay(entries, filters, query, emptyMap(), LocalPlaylistSortMode.PLAYLIST_ORDER)

    private fun entry(
        id: Long,
        type: StreamType = StreamType.VIDEO_STREAM,
        duration: Long = 600,
        progress: Long = 0
    ) = PlaylistStreamEntry(
        streamEntity = StreamEntity(
            uid = id,
            serviceId = 0,
            url = "https://example.test/video/$id",
            title = "Video $id",
            streamType = type,
            duration = duration,
            uploader = "Example"
        ),
        streamId = id,
        joinIndex = (id - 1).toInt(),
        progressMillis = progress
    )
}
