/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ListControlsHeaderTest {
    @Test
    fun capabilityHiddenContentRowsStayHiddenAfterCollapseAndBypass() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val binding = FragmentPlaylistBinding.inflate(LayoutInflater.from(context))
        val chips = binding.streamFilterChips
        val header = ListControlsHeader(
            binding.historyQuickFiltersPanel,
            binding.historyQuickFiltersEnabled,
            binding.historyQuickFiltersExpand,
            chips
        )
        var enabled = true
        var collapsed = false
        val saved = "WATCHED,DOWNLOADED"
        val changes = mutableListOf<String>()
        StreamFilterControls.bind(chips, saved, false) { }
        header.bind(enabled, collapsed, true, { value ->
            enabled = value
            changes += ListControlsHeader.effectiveSelection(saved, value)
            header.update(enabled, collapsed, true)
        }, {
            collapsed = !collapsed
            header.update(enabled, collapsed, true)
        })
        assertFalse(chips.streamFilterScroll.isVisible)
        binding.historyQuickFiltersExpand.performClick()
        assertFalse(chips.root.isVisible)
        binding.historyQuickFiltersEnabled.performClick()
        assertEquals(listOf(""), changes)
        binding.historyQuickFiltersExpand.performClick()
        assertTrue(chips.root.isVisible)
        assertFalse(chips.streamFilterScroll.isVisible)
        assertFalse(chips.filterDownloaded.isEnabled)
        assertTrue(chips.filterDownloaded.isChecked)
        binding.historyQuickFiltersEnabled.performClick()
        assertEquals(listOf("", saved), changes)
        assertTrue(chips.filterDownloaded.isEnabled)
    }
}
