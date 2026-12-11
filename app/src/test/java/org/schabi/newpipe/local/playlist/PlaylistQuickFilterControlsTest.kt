/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.playlist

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
import org.schabi.newpipe.databinding.FragmentPlaylistBinding
import org.schabi.newpipe.databinding.LocalPlaylistHeaderBinding
import org.schabi.newpipe.util.StreamFilterControls

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PlaylistQuickFilterControlsTest {
    @Test
    fun collapseAndBypassPreserveChipSelectionsAndPlaylistActions() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val binding = FragmentPlaylistBinding.inflate(LayoutInflater.from(context))
        val chips = binding.listControls.streamFilterChips
        assertFalse(binding.listControls.historyQuickFiltersPanel.isVisible)
        val saved = "UNWATCHED,DOWNLOADED"
        StreamFilterControls.bind(chips, saved, true, true) { }
        val header = LocalPlaylistHeaderBinding.inflate(LayoutInflater.from(context))
        PlaylistCompactControls.update(header.root, false)
        val checked = chips.watchFilterChipGroup.checkedChipIds
        var enabled = true
        var collapsed = false
        var queryChanges = 0
        PlaylistQuickFilterControls.bind(binding, enabled, collapsed, { value ->
            enabled = value
            queryChanges++
            PlaylistQuickFilterControls.update(binding, enabled, collapsed)
        }, {
            collapsed = !collapsed
            PlaylistQuickFilterControls.update(binding, enabled, collapsed)
        })
        binding.listControls.historyQuickFiltersExpand.performClick()
        assertFalse(chips.streamFilterScroll.isVisible)
        assertEquals(View.GONE, chips.watchFilterScroll.visibility)
        assertTrue(header.localPlaylistEditControls.isVisible)
        val row = chips.streamFilterDownloadedControls
        row.measure(
            View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        assertEquals(0, row.measuredHeight)
        assertTrue(header.collectionSelectMove.isVisible)
        assertEquals(saved, PlaylistQuickFilterControls.effectiveSelection(saved, enabled))
        assertEquals(0, queryChanges)
        binding.listControls.historyQuickFiltersEnabled.isChecked = false
        assertEquals("", PlaylistQuickFilterControls.effectiveSelection(saved, enabled))
        assertEquals(1, queryChanges)
        binding.listControls.historyQuickFiltersExpand.performClick()
        assertTrue(chips.streamFilterScroll.isVisible)
        assertTrue(chips.watchFilterScroll.isVisible)
        assertFalse(chips.filterDownloaded.isEnabled)
        assertTrue(chips.filterDownloaded.isChecked)
        assertEquals(checked, chips.watchFilterChipGroup.checkedChipIds)
        binding.listControls.historyQuickFiltersEnabled.isChecked = true
        assertTrue(chips.filterDownloaded.isEnabled)
        assertEquals(saved, PlaylistQuickFilterControls.effectiveSelection(saved, enabled))
        assertEquals(checked, chips.watchFilterChipGroup.checkedChipIds)
        assertEquals(2, queryChanges)
    }
}
