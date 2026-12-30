/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.preference.PreferenceManager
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
import org.schabi.newpipe.util.ListControlsHeader
import org.schabi.newpipe.util.StreamFilterControls

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HistoryQuickFilterControlsTest {
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-mdpi")
    fun dateAndSortRemainAccessibleWhenFiltersAreCollapsedOrHidden() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val binding = FragmentPlaylistBinding.inflate(LayoutInflater.from(context))
        val controls = binding.listControls
        val filters = controls.streamFilterChips
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        fun measure(width: Int) {
            controls.root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            controls.root.layout(0, 0, width, controls.root.measuredHeight)
        }
        StreamFilterControls.bind(filters, "UPCOMING,WATCHED", true) { }
        HistoryQuickFilterControls.bind(binding, true, false, {}, {})
        ListControlsHeader.setSortVisible(controls, true)
        ListControlsHeader.setDateJumpVisible(controls, true)
        measure(320)
        assertEquals(LinearLayout.VERTICAL, filters.root.orientation)
        val stacked = controls.root.height
        measure(360)
        assertEquals(LinearLayout.HORIZONTAL, filters.root.orientation)
        assertTrue(controls.root.height < stacked)
        assertTrue(filters.streamFilterScroll.right < filters.streamFilterDownloadedControls.left)
        assertTrue(filters.filterUpcoming.isChecked && filters.filterWatched.isChecked)
        assertEquals(48, controls.historyDateJumpButton.width)
        assertEquals(context.getString(R.string.history_jump_to_date), controls.historyDateJumpButton.contentDescription)
        assertTrue(controls.sortButton.right <= controls.historyDateJumpButton.left)
        assertFalse(controls.listControlsActions.isVisible)
        HistoryQuickFilterControls.update(binding, true, true)
        assertFalse(filters.root.isVisible)
        assertTrue(controls.historyQuickFiltersPanel.isVisible)
        try {
            preferences.edit().putBoolean("show_list_quick_filters", false).commit()
            HistoryQuickFilterControls.bind(binding, true, false, {}, {})
            assertFalse(filters.root.isVisible)
            assertFalse(controls.historyQuickFiltersEnabled.isVisible)
            assertTrue(controls.historyQuickFiltersPanel.isVisible)
            assertTrue(controls.sortButton.isVisible && controls.historyDateJumpButton.isVisible)
            ListControlsHeader.setDateJumpVisible(controls, false)
            assertTrue(controls.sortButton.isVisible && controls.historyQuickFiltersPanel.isVisible)
        } finally {
            preferences.edit().remove("show_list_quick_filters").commit()
        }
    }

    @Test
    @Config(sdk = [23], qualifiers = "ar-ldrtl-w360dp-h800dp-port-mdpi")
    fun adjacentGroupsStayWithinTheHeaderInRtl() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val binding = FragmentPlaylistBinding.inflate(LayoutInflater.from(context))
        val chips = binding.listControls.streamFilterChips
        StreamFilterControls.bind(chips, "UPCOMING,WATCHED", true) { }
        HistoryQuickFilterControls.bind(binding, true, false, {}, {})
        val row = chips.root
        row.layoutDirection = View.LAYOUT_DIRECTION_RTL
        for (width in listOf(360, 361)) {
            row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            row.layout(0, 0, width, row.measuredHeight)
            assertEquals(LinearLayout.HORIZONTAL, row.orientation)
            assertTrue(chips.streamFilterDownloadedControls.left >= 0)
            assertTrue(chips.streamFilterDownloadedControls.right < chips.streamFilterScroll.left)
            assertTrue(chips.streamFilterScroll.right <= width)
        }
    }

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
