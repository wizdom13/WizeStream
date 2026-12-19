/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.bookmark

import org.schabi.newpipe.database.LocalItem
import org.schabi.newpipe.database.LocalItem.LocalItemType.PLAYLIST_LOCAL_ITEM
import org.schabi.newpipe.database.LocalItem.LocalItemType.PLAYLIST_REMOTE_ITEM

/** Derives presentation rows without changing the library's saved, mixed edit order. */
internal object BookmarkPlaylistSections {
    @JvmStatic
    fun order(items: List<LocalItem>): List<LocalItem> {
        val (user, remaining) = items.partition { it.localItemType == PLAYLIST_LOCAL_ITEM }
        val (bookmarked, other) = remaining.partition { it.localItemType == PLAYLIST_REMOTE_ITEM }
        return user + bookmarked + other
    }

    @JvmStatic
    fun labels(ordered: List<LocalItem>, userLabel: String, bookmarkedLabel: String): Map<Int, String> = buildMap {
        val user = ordered.indexOfFirst { it.localItemType == PLAYLIST_LOCAL_ITEM }
        val bookmarked = ordered.indexOfFirst { it.localItemType == PLAYLIST_REMOTE_ITEM }
        if (user >= 0) put(user, userLabel)
        if (bookmarked >= 0) put(bookmarked + size, bookmarkedLabel)
    }
}
