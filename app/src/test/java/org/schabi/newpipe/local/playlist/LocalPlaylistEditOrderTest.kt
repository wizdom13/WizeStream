/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.playlist

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.schabi.newpipe.R
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.ListSeparators

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocalPlaylistEditOrderTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val profile = "playlist-edit-profile"

    @Test
    fun reversedDragSurvivesRedisplayAndPreservesDuplicateOccurrences() {
        val original = listOf(entry(7, 0), entry(8, 1), entry(7, 2), entry(9, 3))
        val saved = original.toMutableList()
        val mode = LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER
        LocalPlaylistSortPreferences.set(context, profile, 1, mode)
        val displayed = LocalPlaylistSorting.sort(original, mode).toMutableList()
        displayed.add(2, displayed.removeAt(0))

        val updated = LocalPlaylistEditOrder.afterMove(context, profile, 1, saved, displayed, mode.name)

        assertEquals(mode.name, updated)
        assertEquals(mode, LocalPlaylistSortPreferences.get(context, profile, 1))
        assertEquals(listOf(0, 3, 1, 2), saved.map { it.joinIndex })
        assertEquals(listOf(7L, 9L, 8L, 7L), saved.map { it.streamId })
        val reopened = LocalPlaylistSorting.sort(saved, mode)
        displayed.zip(reopened).forEach { (expected, actual) -> assertSame(expected, actual) }
    }

    @Test
    fun capturingAnUnchangedReverseViewDoesNotRewriteTheSavedOrder() {
        val original = listOf(entry(7, 0), entry(8, 1), entry(7, 2))
        val saved = original.toMutableList()
        val separators = headings(original, mapOf(1 to "Section"))
        LocalPlaylistEditOrder.capture(saved, original.reversed(), LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER.name, false)
        assertEquals(original, saved)
        assertEquals(mapOf(1 to "Section"), separators.labels(saved))
    }

    @Test
    fun reverseMoveUsesTheExactDuplicateOccurrenceAndMovesIndependentHeadings() {
        val original = listOf(entry(7, 0), entry(8, 1), entry(7, 2), entry(9, 3))
        val saved = original.toMutableList()
        val mode = LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER.name
        val displayed = original.reversed().toMutableList()
        val separators = headings(original, mapOf(1 to "Section"))
        val move = LocalPlaylistEditOrder.beforeMove(saved, displayed, 3, 0, mode, false, false, separators)
        displayed.add(0, displayed.removeAt(3))

        assertEquals(mode, LocalPlaylistEditOrder.afterMove(context, profile, 1, saved, displayed, mode, move))

        assertEquals(listOf(1, 2, 3, 0), saved.map { it.joinIndex })
        assertSame(original[0], saved.last())
        assertSame(original[2], saved[1])
        assertEquals(mapOf(0 to "Section"), separators.labels(saved))
    }

    @Test
    fun metadataConversionRetainsStartingHeadingPositionsAndMovesThemOnLaterHiddenCallbacks() {
        val original = listOf(entry(7, 0, 10), entry(8, 1, 50), entry(7, 2, 10), entry(9, 3, 30))
        val saved = original.toMutableList()
        var mode = LocalPlaylistSortMode.LONGEST_FIRST.name
        val displayed = LocalPlaylistSorting.sort(original, LocalPlaylistSortMode.LONGEST_FIRST).toMutableList()
        val separators = headings(original, mapOf(2 to "Section"))
        val first = LocalPlaylistEditOrder.beforeMove(saved, displayed, 0, 1, mode, false, false, separators)
        displayed.add(1, displayed.removeAt(0))
        mode = LocalPlaylistEditOrder.afterMove(context, profile, 1, saved, displayed, mode, first)
        assertEquals(LocalPlaylistSortMode.PLAYLIST_ORDER.name, mode)
        assertEquals(listOf(3, 1, 0, 2), saved.map { it.joinIndex })
        assertEquals(mapOf(2 to "Section"), separators.labels(saved))

        // No rebind occurs between onMove callbacks: the sort is custom, but headings are hidden.
        val second = LocalPlaylistEditOrder.beforeMove(saved, displayed, 1, 2, mode, false, false, separators)
        displayed.add(2, displayed.removeAt(1))
        mode = LocalPlaylistEditOrder.afterMove(context, profile, 1, saved, displayed, mode, second)

        assertEquals(LocalPlaylistSortMode.PLAYLIST_ORDER.name, mode)
        assertEquals(listOf(3, 0, 1, 2), saved.map { it.joinIndex })
        assertEquals(mapOf(1 to "Section"), separators.labels(saved))
        assertSame(original[0], saved[1])
        assertSame(original[2], saved[3])
    }

    @Test
    fun visibleHeadingsAreNotMovedTwiceAndFilteredOrNoOpMovesCannotChangeThem() {
        val original = listOf(entry(7, 0), entry(8, 1), entry(7, 2))
        val saved = original.toMutableList()
        val displayed = original.toMutableList()
        val mode = LocalPlaylistSortMode.PLAYLIST_ORDER.name
        val separators = headings(original, mapOf(1 to "Section"))
        assertNull(LocalPlaylistEditOrder.beforeMove(saved, displayed, 0, 1, mode, true, false, separators))
        assertNull(LocalPlaylistEditOrder.beforeMove(saved, displayed, 0, 0, mode, false, false, separators))
        assertEquals(mapOf(1 to "Section"), separators.labels(saved))

        val move = LocalPlaylistEditOrder.beforeMove(saved, displayed, 0, 1, mode, false, true, separators)
        assertNull(move)
        displayed.add(1, displayed.removeAt(0))
        // The visible adapter already moved row zero past row two, with the heading between them.
        separators.move(displayed, 0, 2)
        LocalPlaylistEditOrder.afterMove(context, profile, 1, saved, displayed, mode, move)

        assertEquals(listOf(1, 0, 2), saved.map { it.joinIndex })
        assertEquals(mapOf(0 to "Section"), separators.labels(saved))
    }

    @Test
    fun filteredAndAutomaticallySortedViewsCannotOverwriteHiddenOrSavedEntries() {
        val original = listOf(entry(7, 0), entry(8, 1), entry(7, 2))
        for (mode in LocalPlaylistSortMode.entries) {
            val saved = original.toMutableList()
            LocalPlaylistEditOrder.capture(saved, listOf(original[2]), mode.name, true)
            assertEquals(original, saved)
            if (mode !in setOf(LocalPlaylistSortMode.PLAYLIST_ORDER, LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER)) {
                LocalPlaylistEditOrder.capture(saved, original.reversed(), mode.name, false)
                assertEquals(original, saved)
            }
        }
    }

    @Test
    fun firstMetadataSortedMoveBecomesCustomOrderOnlyForTheEditedPlaylist() {
        for (mode in LocalPlaylistSortMode.entries.filter { it !in setOf(LocalPlaylistSortMode.PLAYLIST_ORDER, LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER) }) {
            val original = listOf(entry(1, 0, 10), entry(2, 1, 50), entry(3, 2, 30))
            val saved = original.toMutableList()
            val displayed = LocalPlaylistSorting.sort(original, mode).toMutableList()
            LocalPlaylistSortPreferences.set(context, profile, 1, mode)
            LocalPlaylistSortPreferences.set(context, profile, 2, mode)
            LocalPlaylistSortPreferences.set(context, "another-profile", 1, mode)
            displayed.add(1, displayed.removeAt(0))

            val updated = LocalPlaylistEditOrder.afterMove(context, profile, 1, saved, displayed, mode.name)

            assertEquals(LocalPlaylistSortMode.PLAYLIST_ORDER.name, updated)
            assertEquals(displayed, saved)
            assertEquals(displayed, LocalPlaylistSorting.sort(saved, LocalPlaylistSortPreferences.get(context, profile, 1)))
            assertEquals(mode, LocalPlaylistSortPreferences.get(context, profile, 2))
            assertEquals(mode, LocalPlaylistSortPreferences.get(context, "another-profile", 1))
            assertEquals(context.getString(R.string.local_playlist_custom_order_applied), ShadowToast.getTextOfLatestToast())
        }
    }

    private fun headings(items: List<PlaylistStreamEntry>, labels: Map<Int, String>): ListSeparators = ListSeparators(context, profile, "playlist:1").also {
        assertTrue(it.commitSelection(items, it.labels(items), labels) { true })
    }

    private fun entry(id: Long, index: Int, duration: Long = 60) = PlaylistStreamEntry(
        streamEntity = StreamEntity(
            uid = id,
            serviceId = 0,
            url = "https://example.com/watch/$id",
            title = "Video $id",
            streamType = StreamType.VIDEO_STREAM,
            duration = duration,
            uploader = "Channel",
            viewCount = duration
        ),
        progressMillis = 0,
        streamId = id,
        joinIndex = index
    )
}
