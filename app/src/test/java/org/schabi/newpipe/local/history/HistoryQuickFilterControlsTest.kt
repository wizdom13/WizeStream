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
        assertFalse(binding.listControls.historyQuickFiltersPanel.isVisible)
        assertFalse(binding.listControls.sortButton.isVisible)
        val saved = "UNWATCHED"
        StreamFilterControls.bind(binding.listControls.streamFilterChips, saved, true, true, true, true) { }
        val checked = binding.listControls.streamFilterChips.watchFilterChipGroup.checkedChipIds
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

        binding.listControls.historyQuickFiltersExpand.performClick()
        assertFalse(binding.listControls.streamFilterChips.root.isVisible)
        assertEquals(saved, HistoryQuickFilterControls.effectiveSelection(saved, enabled))
        assertEquals(0, queryChanges)
        binding.listControls.historyQuickFiltersEnabled.isChecked = false
        assertEquals("", HistoryQuickFilterControls.effectiveSelection(saved, enabled))
        assertEquals(1, queryChanges)
        binding.listControls.historyQuickFiltersExpand.performClick()
        assertTrue(binding.listControls.streamFilterChips.root.isVisible)
        assertFalse(binding.listControls.streamFilterChips.filterWatchAll.isEnabled)
        assertEquals(checked, binding.listControls.streamFilterChips.watchFilterChipGroup.checkedChipIds)
        binding.listControls.historyQuickFiltersEnabled.isChecked = true
        assertTrue(binding.listControls.streamFilterChips.filterWatchAll.isEnabled)
        assertEquals(saved, HistoryQuickFilterControls.effectiveSelection(saved, enabled))
        assertEquals(checked, binding.listControls.streamFilterChips.watchFilterChipGroup.checkedChipIds)
        assertEquals(2, queryChanges)
        assertEquals(binding.listControls.historyDateJumpButton.parent, binding.listControls.sortButton.parent)
    }
}
