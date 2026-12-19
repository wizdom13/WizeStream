/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import android.app.Application
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.preference.PreferenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentFeedBinding
import org.schabi.newpipe.util.ListControlsHeader
import org.schabi.newpipe.util.StreamFilterControls

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FeedQuickFilterControlsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val profile = "first-profile"
    private val selection = "VIDEOS,WATCHED,DOWNLOADED"

    @Before
    fun setup() {
        preferences.edit().clear().putString(FeedFragment.streamFilterPreferenceKey(-1), selection).commit()
    }

    @After
    fun cleanup() {
        preferences.edit().clear().commit()
    }

    @Test
    fun collapseOnlyHidesTheRowsAndBypassRestoresEverySelectedChip() {
        val binding = binding()
        val state = FeedQuickFilterState(preferences, profile, -1)
        val applied = mutableListOf<String>()
        var selectionChanges = 0
        StreamFilterControls.bind(binding.listControls.streamFilterChips, selection, true) { selectionChanges++ }
        FeedQuickFilterControls.bind(binding, state) { applied += state.selection(selection).encode() }

        binding.listControls.historyQuickFiltersExpand.performClick()
        assertTrue(state.collapsed)
        assertEquals(View.GONE, binding.listControls.streamFilterChips.root.visibility)
        assertTrue(binding.listControls.root.isVisible)
        assertEquals(selection, state.selection(selection).encode())
        assertTrue(applied.isEmpty())
        assertEquals(context.getString(R.string.feed_quick_filters_expand), binding.listControls.historyQuickFiltersExpand.contentDescription)

        binding.listControls.historyQuickFiltersEnabled.performClick()
        assertFalse(state.enabled)
        assertEquals(listOf(""), applied)
        assertEquals(View.GONE, binding.listControls.streamFilterChips.root.visibility)
        binding.listControls.historyQuickFiltersExpand.performClick()
        assertFalse(state.collapsed)
        assertTrue(binding.listControls.streamFilterChips.root.isVisible)
        val selectedChips = listOf(binding.listControls.streamFilterChips.filterVideos, binding.listControls.streamFilterChips.filterWatched, binding.listControls.streamFilterChips.filterDownloaded)
        selectedChips.forEach {
            assertTrue(it.isChecked)
            assertFalse(it.isEnabled)
        }

        binding.listControls.historyQuickFiltersEnabled.performClick()
        assertTrue(state.enabled)
        assertEquals(listOf("", selection), applied)
        selectedChips.forEach {
            assertTrue(it.isChecked)
            assertTrue(it.isEnabled)
        }
        assertEquals(0, selectionChanges)
        assertEquals(selection, preferences.getString(FeedFragment.streamFilterPreferenceKey(-1), null))
    }

    @Test
    fun filtersRemainInteractiveWhenBoundDuringRefresh() {
        val binding = binding()
        binding.refreshProgressContainer.isVisible = true
        val state = FeedQuickFilterState(preferences, profile, -1)
        var changes = 0
        FeedQuickFilterControls.bind(binding, state) { changes++ }
        assertTrue(binding.listControls.root.isVisible)
        binding.listControls.historyQuickFiltersEnabled.performClick()
        assertEquals(1, changes)
        assertTrue(binding.refreshProgressContainer.isVisible)
    }

    @Test
    fun refreshRestoresTheChosenPresentationWithoutReenablingBypassedFilters() {
        for (collapsed in listOf(false, true)) {
            val binding = binding()
            val state = FeedQuickFilterState(preferences, profile, if (collapsed) 42 else -1)
            if (collapsed) state.toggleCollapsed()
            state.enabled = false
            var filterChanges = 0
            StreamFilterControls.bind(binding.listControls.streamFilterChips, selection, true) { }
            FeedQuickFilterControls.bind(binding, state) { filterChanges++ }

            binding.refreshProgressContainer.isVisible = true
            FeedQuickFilterControls.update(binding, state)
            assertTrue(binding.listControls.root.isVisible)
            assertEquals(!collapsed, binding.listControls.streamFilterChips.root.isVisible)
            assertTrue(binding.listControls.streamFilterChips.filterDownloaded.isChecked)
            assertFalse(binding.listControls.streamFilterChips.filterDownloaded.isEnabled)
            binding.refreshProgressContainer.isVisible = false
            FeedQuickFilterControls.update(binding, state)

            assertTrue(binding.listControls.root.isVisible)
            assertEquals(!collapsed, binding.listControls.streamFilterChips.root.isVisible)
            assertEquals(collapsed, state.collapsed)
            assertFalse(binding.listControls.historyQuickFiltersEnabled.isChecked)
            assertTrue(binding.listControls.streamFilterChips.filterDownloaded.isChecked)
            assertFalse(binding.listControls.streamFilterChips.filterDownloaded.isEnabled)
            assertEquals(0, filterChanges)
        }
    }

    @Test
    fun restoredStateBelongsOnlyToItsOriginalFeedAndProfileAndBypassIsNotPermanent() {
        val state = FeedQuickFilterState(preferences, profile, -1)
        state.enabled = false
        state.toggleCollapsed()
        val saved = Bundle().also(state::save)
        val restored = FeedQuickFilterState(preferences, profile, -1, saved)
        val binding = binding()
        StreamFilterControls.bind(binding.listControls.streamFilterChips, selection, true) { }
        FeedQuickFilterControls.bind(binding, restored) { }
        assertTrue(restored.collapsed)
        assertFalse(restored.enabled)
        assertFalse(binding.listControls.streamFilterChips.root.isVisible)
        assertFalse(binding.listControls.historyQuickFiltersEnabled.isChecked)
        assertTrue(binding.listControls.streamFilterChips.filterDownloaded.isChecked)

        val freshSession = FeedQuickFilterState(preferences, profile, -1)
        assertTrue(freshSession.enabled)
        assertTrue(freshSession.collapsed)
        for (other in listOf(FeedQuickFilterState(preferences, profile, 42, saved), FeedQuickFilterState(preferences, "other-profile", -1, saved))) {
            assertTrue(other.enabled)
            assertFalse(other.collapsed)
        }
        binding.listControls.historyQuickFiltersEnabled.performClick()
        assertEquals(selection, restored.selection(selection).encode())
        assertEquals(selection, preferences.getString(FeedFragment.streamFilterPreferenceKey(-1), null))
    }

    @Test
    fun sortSharesOneRowAndRemainsIndependentOfTheSwitchAndCollapse() {
        val binding = binding()
        val controls = binding.listControls
        val state = FeedQuickFilterState(preferences, profile, -1)
        var sorts = 0
        var filterChanges = 0
        ListControlsHeader.setSortVisible(controls, true)
        ListControlsHeader.setSortLabel(controls, "Publication", "Sort feed")
        controls.sortButton.setOnClickListener { sorts++ }
        StreamFilterControls.bind(controls.streamFilterChips, selection, true) { }
        FeedQuickFilterControls.bind(binding, state) { filterChanges++ }

        assertSame(controls.historyQuickFiltersPanel, controls.sortButton.parent)
        assertSame(controls.sortButton, controls.historyQuickFiltersPanel.getChildAt(0))
        assertSame(controls.historyQuickFiltersEnabled, controls.historyQuickFiltersPanel.getChildAt(1))
        assertSame(controls.historyQuickFiltersExpand, controls.historyQuickFiltersPanel.getChildAt(2))
        assertEquals(1, controls.sortButtonText.maxLines)
        val width = (360 * context.resources.displayMetrics.density).toInt()
        controls.root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        controls.root.layout(0, 0, width, controls.root.measuredHeight)
        assertTrue(controls.sortButton.right <= controls.historyQuickFiltersEnabled.left)
        assertEquals(1, controls.sortButtonText.lineCount)
        assertEquals(0, controls.sortButtonText.layout.getEllipsisCount(0))
        assertEquals(1f, (controls.historyQuickFiltersEnabled.layoutParams as LinearLayout.LayoutParams).weight, 0f)
        assertEquals(context.getString(R.string.feed_quick_filters), controls.historyQuickFiltersEnabled.text.toString())
        assertEquals("Publication", controls.sortButtonText.text.toString())
        assertFalse(controls.listControlsActions.isVisible)
        assertFalse(controls.listControlsActionSpacer.isVisible)

        controls.historyQuickFiltersExpand.performClick()
        assertTrue(controls.sortButton.isVisible)
        assertFalse(controls.streamFilterChips.root.isVisible)
        controls.sortButton.performClick()
        assertEquals(1, sorts)
        assertEquals(0, filterChanges)
        controls.historyQuickFiltersEnabled.performClick()
        assertFalse(state.enabled)
        assertEquals(1, filterChanges)
        assertEquals(1, sorts)
        assertTrue(controls.sortButton.isVisible)

        binding.refreshProgressContainer.isVisible = true
        FeedQuickFilterControls.update(binding, state)
        assertTrue(controls.root.isVisible)
        assertTrue(controls.sortButton.isVisible)
        assertFalse(controls.streamFilterChips.root.isVisible)
        controls.sortButton.performClick()
        assertEquals(2, sorts)
        assertEquals(1, filterChanges)
        assertFalse(state.enabled)
        binding.refreshProgressContainer.isVisible = false
        FeedQuickFilterControls.update(binding, state)
        assertTrue(controls.root.isVisible)
        assertTrue(controls.sortButton.isVisible)

        FeedQuickFilterControls.bind(binding, state) { filterChanges++ }
        assertEquals(3, controls.historyQuickFiltersPanel.childCount)
        assertFalse(controls.listControlsActions.isVisible)
    }

    private fun binding(): FragmentFeedBinding {
        val themed = ContextThemeWrapper(context, R.style.LightTheme)
        return FragmentFeedBinding.inflate(LayoutInflater.from(themed))
    }
}
