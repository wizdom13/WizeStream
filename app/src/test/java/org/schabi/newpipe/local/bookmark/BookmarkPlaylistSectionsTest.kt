/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.bookmark

import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.database.LocalItem
import org.schabi.newpipe.database.LocalItem.LocalItemType
import org.schabi.newpipe.database.LocalItem.LocalItemType.PLAYLIST_LOCAL_ITEM
import org.schabi.newpipe.database.LocalItem.LocalItemType.PLAYLIST_REMOTE_ITEM
import org.schabi.newpipe.database.LocalItem.LocalItemType.STATISTIC_STREAM_ITEM

class BookmarkPlaylistSectionsTest {
    private data class Item(val name: String, override val localItemType: LocalItemType) : LocalItem

    @Test
    fun groupsPlaylistsInStableOrderAndLeavesTheSavedSequenceAlone() {
        val remoteA = Item("remote A", PLAYLIST_REMOTE_ITEM)
        val localA = Item("local A", PLAYLIST_LOCAL_ITEM)
        val remoteB = Item("remote B", PLAYLIST_REMOTE_ITEM)
        val localB = Item("local B", PLAYLIST_LOCAL_ITEM)
        val note = Item("note", STATISTIC_STREAM_ITEM)
        val canonical = arrayListOf(remoteA, localA, remoteB, localB, note)

        val grouped = BookmarkPlaylistSections.order(canonical)

        assertEquals(listOf(localA, localB, remoteA, remoteB, note), grouped)
        assertEquals(mapOf(0 to "User", 3 to "Bookmarked"), BookmarkPlaylistSections.labels(grouped, "User", "Bookmarked"))
        assertEquals(listOf(remoteA, localA, remoteB, localB, note), canonical)
    }

    @Test
    fun omitsEmptySectionsEvenAfterItemsAreRemovedFromTheDisplayedList() {
        val remote = Item("only bookmark", PLAYLIST_REMOTE_ITEM)
        val note = Item("note", STATISTIC_STREAM_ITEM)
        assertEquals(mapOf(0 to "Bookmarked"), BookmarkPlaylistSections.labels(listOf(remote, note), "User", "Bookmarked"))
        assertEquals(emptyMap<Int, String>(), BookmarkPlaylistSections.labels(listOf(note), "User", "Bookmarked"))
    }
}
