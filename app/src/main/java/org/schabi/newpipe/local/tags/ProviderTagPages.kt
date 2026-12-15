/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import org.schabi.newpipe.extractor.plugin.TagCatalogEntry

/** Only the newest page owns a continuation. Back/forward navigation never replays a cursor. */
internal class ProviderTagPages {
    private val pages = mutableListOf<List<TagCatalogEntry>>()
    private var index = -1
    private var continuation: String? = null

    val entries: List<TagCatalogEntry> get() = pages.getOrNull(index).orEmpty()
    val hasPrevious: Boolean get() = index > 0
    val hasForward: Boolean get() = index < pages.lastIndex
    val nextCursor: String? get() = if (hasForward) null else continuation

    fun move(forward: Boolean): Boolean {
        if (if (forward) !hasForward else !hasPrevious) return false
        index += if (forward) 1 else -1
        return true
    }

    fun restart(keepVisible: Boolean) {
        // A fresh provider request invalidates the old cursor even if the refresh fails.
        continuation = null
        if (!keepVisible) {
            pages.clear()
            index = -1
        }
    }

    fun accept(rows: List<TagCatalogEntry>, next: String?, first: Boolean) {
        if (first) restart(false)
        pages.add(rows.toList())
        if (pages.size > 3) pages.removeAt(0)
        index = pages.lastIndex
        continuation = next
    }
}
