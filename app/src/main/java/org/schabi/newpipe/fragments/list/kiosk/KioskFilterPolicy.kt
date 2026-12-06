/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import org.schabi.newpipe.extractor.plugin.KioskBrowseRequest
import org.schabi.newpipe.extractor.plugin.KioskFilterGroup
import org.schabi.newpipe.extractor.plugin.KioskFilterLimits

/** Validate provider metadata and the shape of a selection before invoking an extractor. */
internal object KioskFilterPolicy {
    fun schema(groups: List<KioskFilterGroup>): List<KioskFilterGroup> {
        require(groups.size <= KioskFilterLimits.MAX_GROUPS)
        require(groups.map { it.id }.distinct().size == groups.size)
        return groups.toList()
    }

    fun validate(request: KioskBrowseRequest, groups: List<KioskFilterGroup>) {
        val byId = schema(groups).associateBy { it.id }
        for ((id, values) in request.selections) {
            val group = requireNotNull(byId[id]) { "Unknown kiosk filter group" }
            require(values.size <= group.maxSelections) { "Too many selected filter options" }
            if (!group.searchable) {
                val allowed = group.options.mapTo(hashSetOf()) { it.id }
                require(values.all { it in allowed }) { "Unsupported kiosk filter option" }
            }
            // Dynamic option IDs are opaque and must also be verified by the provider.
        }
    }

    fun requireSearch(group: KioskFilterGroup, query: String, cursor: String?) {
        require(group.searchable)
        require(query.length <= KioskFilterLimits.MAX_QUERY_LENGTH && query.none(Char::isISOControl))
        require(cursor == null || cursor.isNotBlank() && cursor.length <= KioskFilterLimits.MAX_CURSOR_LENGTH)
    }
}
