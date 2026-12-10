/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import androidx.core.view.isVisible
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentPlaylistBinding
import org.schabi.newpipe.util.StreamFilterControls

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HistoryQuickFilterControlsTest {
    @Test
    fun collapseAndBypassAreIndependentAndPreserveSelectedChips() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val binding = FragmentPlaylistBinding.inflate(LayoutInflater.from(context))
        assertFalse(binding.historyQuickFiltersPanel.isVisible)
        assertFalse(binding.sortButton.isVisible)
        val saved = "UNWATCHED"
        StreamFilterControls.bind(binding.streamFilterChips, saved, true, true, true, true) { }
        val checked = binding.streamFilterChips.watchFilterChipGroup.checkedChipIds
        var enabled = true
        var collapsed = false
        var queryChanges = 0
        HistoryQuickFilterControls.bind(binding, enabled, collapsed, { value ->
            enabled = value
            queryChanges++
            HistoryQuickFilterControls.update(binding, enabled, collapsed)
        }, {
            collapsed = !collapsed
            HistoryQuickFilterControls.update(binding, enabled, collapsed)
        })

        binding.historyQuickFiltersExpand.performClick()
        assertFalse(binding.streamFilterChips.root.isVisible)
        assertEquals(saved, HistoryQuickFilterControls.effectiveSelection(saved, enabled))
        assertEquals(0, queryChanges)
        binding.historyQuickFiltersEnabled.isChecked = false
        assertEquals("", HistoryQuickFilterControls.effectiveSelection(saved, enabled))
        assertEquals(1, queryChanges)
        binding.historyQuickFiltersExpand.performClick()
        assertTrue(binding.streamFilterChips.root.isVisible)
        assertFalse(binding.streamFilterChips.filterWatchAll.isEnabled)
        assertEquals(checked, binding.streamFilterChips.watchFilterChipGroup.checkedChipIds)
        binding.historyQuickFiltersEnabled.isChecked = true
        assertTrue(binding.streamFilterChips.filterWatchAll.isEnabled)
        assertEquals(saved, HistoryQuickFilterControls.effectiveSelection(saved, enabled))
        assertEquals(checked, binding.streamFilterChips.watchFilterChipGroup.checkedChipIds)
        assertEquals(2, queryChanges)
        assertEquals(binding.historyDateJumpButton.parent, binding.sortButton.parent)
    }
}
