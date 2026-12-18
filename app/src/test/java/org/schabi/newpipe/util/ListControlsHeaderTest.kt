/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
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
import org.schabi.newpipe.databinding.FragmentChannelTabBinding
import org.schabi.newpipe.databinding.FragmentFeedBinding
import org.schabi.newpipe.databinding.FragmentPlaylistBinding

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ListControlsHeaderTest {
    @Test
    fun capabilityHiddenContentRowsStayHiddenAfterCollapseAndBypass() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val binding = FragmentPlaylistBinding.inflate(LayoutInflater.from(context))
        val chips = binding.listControls.streamFilterChips
        val header = ListControlsHeader(
            binding.listControls.historyQuickFiltersPanel,
            binding.listControls.historyQuickFiltersEnabled,
            binding.listControls.historyQuickFiltersExpand,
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
        binding.listControls.historyQuickFiltersExpand.performClick()
        assertFalse(chips.root.isVisible)
        binding.listControls.historyQuickFiltersEnabled.performClick()
        assertEquals(listOf(""), changes)
        binding.listControls.historyQuickFiltersExpand.performClick()
        assertTrue(chips.root.isVisible)
        assertFalse(chips.streamFilterScroll.isVisible)
        assertFalse(chips.filterDownloaded.isEnabled)
        assertTrue(chips.filterDownloaded.isChecked)
        binding.listControls.historyQuickFiltersEnabled.performClick()
        assertEquals(listOf("", saved), changes)
        assertTrue(chips.filterDownloaded.isEnabled)
    }

    @Test
    fun feedSortStartsTheRowAndPlaylistSortStaysAtTheEnd() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val inflater = LayoutInflater.from(context)
        val headers = listOf(
            FragmentPlaylistBinding.inflate(inflater).listControls,
            FragmentFeedBinding.inflate(inflater).listControls,
            FragmentPlaylistBinding.inflate(inflater).listControls
        )
        headers.forEachIndexed { index, binding ->
            ListControlsHeader.setSortVisible(binding, true)
            ListControlsHeader.setSortLabel(binding, "Newest", "Sort: Newest")
            if (index == 1) {
                ListControlsHeader.of(binding).update(true, false, true)
                ListControlsHeader.placeFeedSortBesideFilters(binding)
            }
            if (index == 2) ListControlsHeader.setDateJumpVisible(binding, true)
            val width = View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)
            val height = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            binding.root.measure(width, height)
            binding.root.layout(0, 0, binding.root.measuredWidth, binding.root.measuredHeight)
            if (index == 1) {
                assertEquals(binding.sortButton.paddingStart, binding.sortButtonIcon.left)
            } else {
                assertEquals(binding.sortButton.width - binding.sortButton.paddingEnd, binding.sortButtonText.right)
                assertTrue(binding.sortButtonIcon.left > binding.sortButton.paddingStart)
            }
        }
    }

    @Test
    fun everySurfaceSharesTheSameHeaderAndSortRemainsAvailableWhenCollapsed() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val inflater = LayoutInflater.from(context)
        val headers = listOf(
            FragmentPlaylistBinding.inflate(inflater).listControls,
            FragmentChannelTabBinding.inflate(inflater).listControls,
            FragmentFeedBinding.inflate(inflater).listControls
        )
        headers.forEach { binding ->
            StreamFilterControls.bind(binding.streamFilterChips, "WATCHED", false) { }
            val controls = ListControlsHeader.of(binding)
            ListControlsHeader.setSortVisible(binding, true)
            ListControlsHeader.setSortLabel(binding, "Newest", "Sort: Newest")
            controls.update(false, true, true)
            assertFalse(binding.streamFilterChips.root.isVisible)
            assertTrue(binding.sortButton.isVisible)
            assertTrue(binding.listControlsActionSpacer.isVisible)
            assertEquals("Newest", binding.sortButtonText.text.toString())
            ListControlsHeader.setDateJumpVisible(binding, true)
            assertFalse(binding.listControlsActionSpacer.isVisible)
            assertEquals(binding.sortButton.parent, binding.historyDateJumpButton.parent)
            ListControlsHeader.setSortVisible(binding, false)
            ListControlsHeader.setDateJumpVisible(binding, false)
            assertFalse(binding.listControlsActions.isVisible)
            controls.update(true, false, true)
            assertTrue(binding.streamFilterChips.root.isVisible)
            assertFalse(binding.streamFilterChips.streamFilterScroll.isVisible)
        }
    }
}
