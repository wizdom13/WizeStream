/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import org.schabi.newpipe.extractor.plugin.KioskFilterGroup

/** A dialog owns its draft; closing it must not mutate the active listing. */
internal class KioskFilterDraft(initial: Map<String, List<String>>) {
    private val selected = initial.mapValuesTo(linkedMapOf()) { (_, ids) -> ids.toMutableList() }

    fun snapshot(): Map<String, List<String>> = selected.mapValues { (_, ids) -> ids.toList() }

    fun isSelected(groupId: String, optionId: String): Boolean = optionId in selected[groupId].orEmpty()

    fun count(groupId: String): Int = selected[groupId].orEmpty().size

    fun toggle(group: KioskFilterGroup, optionId: String): Boolean {
        val ids = selected.getOrPut(group.id) { mutableListOf() }
        if (ids.remove(optionId)) {
            if (ids.isEmpty()) selected.remove(group.id)
            return true
        }
        if (group.maxSelections == 1) ids.clear()
        if (ids.size >= group.maxSelections) return false
        ids.add(optionId)
        return true
    }

    fun clear(groupId: String) {
        selected.remove(groupId)
    }

    fun clearAll() {
        selected.clear()
    }
}
