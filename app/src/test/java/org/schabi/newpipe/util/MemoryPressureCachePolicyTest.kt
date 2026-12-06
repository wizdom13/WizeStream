/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Application
import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@Suppress("DEPRECATION")
class MemoryPressureCachePolicyTest {
    @Test
    fun backgroundAndCriticalPressureReleaseDisposableCache() {
        for (level in listOf(
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
            ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        )) {
            assertEquals(MemoryPressureCachePolicy.Action.CLEAR, MemoryPressureCachePolicy.action(level))
        }
    }

    @Test
    fun uiHiddenAndRunningLowTrimButModerateRunningPressureDoesNotFlush() {
        assertEquals(MemoryPressureCachePolicy.Action.TRIM, MemoryPressureCachePolicy.action(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertEquals(MemoryPressureCachePolicy.Action.TRIM, MemoryPressureCachePolicy.action(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertEquals(MemoryPressureCachePolicy.Action.NONE, MemoryPressureCachePolicy.action(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertEquals(MemoryPressureCachePolicy.Action.NONE, MemoryPressureCachePolicy.action(0))
    }

    @Test
    fun changingDeviceBudgetRetiresOldWritesAndUsesTheNewPressureLimit() {
        val cache = InfoCache.getInstance()
        val originalBudget = cache.budgetUnits
        try {
            cache.configureBudget(ProcessCacheBudget.DEFAULT_EXTRACTOR_UNITS)
            val before = cache.generation
            val lowBudget = ProcessCacheBudget.extractorUnits(true)
            cache.configureBudget(lowBudget)
            assertEquals(30, cache.budgetUnits)
            assertEquals(before + 1, cache.generation)
            cache.configureBudget(lowBudget)
            assertEquals(before + 1, cache.generation)
            assertEquals(15, ProcessCacheBudget.trimmedExtractorUnits(cache.budgetUnits))
            MemoryPressureCachePolicy.apply(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, cache)
            assertEquals(before + 2, cache.generation)
        } finally {
            cache.configureBudget(originalBudget)
            cache.clearCache()
        }
    }

    @Test
    fun pressureRetiresInflightCacheGenerationsWithoutTouchingModerateRunningRequests() {
        val cache = InfoCache.getInstance()
        val before = cache.generation
        MemoryPressureCachePolicy.apply(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE, cache)
        assertEquals(before, cache.generation)
        MemoryPressureCachePolicy.apply(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, cache)
        assertEquals(before + 1, cache.generation)
        MemoryPressureCachePolicy.apply(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, cache)
        assertEquals(before + 2, cache.generation)
    }
}
