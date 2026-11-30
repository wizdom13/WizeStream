/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

/** Stable entry identities survive service renames, package updates and temporary unavailability. */
internal data class ServiceVisibilityState(
    val enabled: Set<String>? = null,
    val known: Set<String> = emptySet()
) {
    val isCustomized: Boolean get() = enabled != null

    fun selectedKeys(allKeys: List<String>, availableKeys: Set<String>): Set<String> {
        val selected = enabled ?: allKeys.toSet()
        // A removed plugin or a restored backup must never leave the browsing selector empty.
        val fallback = allKeys.firstOrNull { it in availableKeys }
        return if (selected.none { it in availableKeys } && fallback != null) {
            selected + fallback
        } else {
            selected
        }
    }

    fun change(key: String, visible: Boolean, allKeys: List<String>, availableKeys: Set<String>): ServiceVisibilityState? {
        val selected = selectedKeys(allKeys, availableKeys)
        val updated = if (visible) selected + key else selected - key
        if (updated.none { it in availableKeys }) return null
        return ServiceVisibilityState(updated, known + allKeys)
    }

    fun showAll(allKeys: List<String>) = ServiceVisibilityState(enabled.orEmpty() + allKeys, known + allKeys)

    fun installedPlugin(key: String): ServiceVisibilityState = if (enabled == null || key in known) {
        this
    } else {
        ServiceVisibilityState(enabled + key, known + key)
    }
}
