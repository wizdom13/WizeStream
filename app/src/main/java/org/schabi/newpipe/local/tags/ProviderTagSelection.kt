/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import java.util.Locale
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry
import org.schabi.newpipe.extractor.plugin.TagCatalogLimits

/** Identity is the provider-issued ID, never a normalized display label. */
internal class ProviderTagSelection {
    private val selected = linkedMapOf<String, TagCatalogEntry>()

    val entries: List<TagCatalogEntry> get() = selected.values.toList()
    fun contains(id: String): Boolean = selected.containsKey(id)

    /** False means the selection limit was reached, not that the tag was deselected. */
    fun toggle(tag: TagCatalogEntry): Boolean {
        if (selected.remove(tag.id) != null) return true
        if (selected.size >= TagCatalogLimits.MAX_SELECTIONS) return false
        selected[tag.id] = tag
        return true
    }

    fun clear() = selected.clear()
}

internal enum class ProviderTagOrder {
    PROVIDER,
    AZ,
    ZA,
    COUNT;

    fun arrange(entries: List<TagCatalogEntry>): List<TagCatalogEntry> = when (this) {
        PROVIDER -> entries
        AZ -> entries.sortedWith(compareBy({ it.label.lowercase(Locale.ROOT) }, { it.id }))
        ZA -> entries.sortedWith(compareByDescending<TagCatalogEntry> { it.label.lowercase(Locale.ROOT) }.thenBy { it.id })
        COUNT -> entries.sortedWith(compareByDescending<TagCatalogEntry> { it.contentCount ?: -1L }.thenBy { it.label.lowercase(Locale.ROOT) }.thenBy { it.id })
    }
}

internal fun unfavoritedProviderTags(entries: List<TagCatalogEntry>, favorites: List<TagCatalogEntry>): List<TagCatalogEntry> {
    val favoriteIds = favorites.mapTo(hashSetOf()) { it.id }
    return entries.filterNot { it.id in favoriteIds }
}
