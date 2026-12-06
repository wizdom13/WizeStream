/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.content.ComponentCallbacks2

/**
 * The extractor cache is disposable. Active playback, download missions, persistent profile
 * data and saved UI state must not be evicted by these process-level notifications.
 */
@Suppress("DEPRECATION")
internal object MemoryPressureCachePolicy {
    internal enum class Action {
        NONE,
        TRIM,
        CLEAR
    }

    fun action(level: Int): Action = when {
        level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> Action.CLEAR
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> Action.CLEAR
        level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> Action.TRIM
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> Action.TRIM
        else -> Action.NONE
    }

    fun apply(level: Int, cache: InfoCache) {
        when (action(level)) {
            Action.NONE -> Unit
            Action.TRIM -> cache.trimForMemoryPressure()
            Action.CLEAR -> cache.clearCache()
        }
    }
}
