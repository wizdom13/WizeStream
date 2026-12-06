/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

/**
 * Device-class budgets for disposable caches, not a whole-process heap limit.
 * Explicit playback buffer settings and durable download input are independently owned.
 */
object ProcessCacheBudget {
    const val DEFAULT_EXTRACTOR_UNITS = 60
    private const val LOW_RAM_EXTRACTOR_UNITS = 30

    @JvmStatic
    fun extractorUnits(lowRam: Boolean): Int = if (lowRam) LOW_RAM_EXTRACTOR_UNITS else DEFAULT_EXTRACTOR_UNITS

    @JvmStatic
    fun trimmedExtractorUnits(maxUnits: Int): Int = (maxUnits / 2).coerceAtLeast(1)

    fun imageMemoryFraction(lowRam: Boolean): Double = if (lowRam) 0.10 else 0.20
}
