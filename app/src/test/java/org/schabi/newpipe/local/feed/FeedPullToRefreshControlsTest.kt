/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import androidx.core.view.isVisible
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.databinding.FragmentFeedBinding

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FeedPullToRefreshControlsTest {
    private fun binding() = FragmentFeedBinding.inflate(LayoutInflater.from(ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)))

    @Test
    fun onlyScopedSwipesBypassTheAggregateThreshold() {
        assertTrue(FeedRefreshControls.forceGroupSwipe(42L))
        assertTrue(FeedRefreshControls.forceGroupSwipe(FeedGroupEntity.GROUP_UNGROUPED_ID))
        assertFalse(FeedRefreshControls.forceGroupSwipe(FeedGroupEntity.GROUP_ALL_ID))
    }

    @Test
    fun disablingTheGestureKeepsTheManualRefreshActionAvailable() {
        val binding = binding()
        binding.refreshProgressContainer.isVisible = false
        binding.swipeRefreshLayout.isRefreshing = true
        var refreshes = 0
        binding.refreshIcon.setOnClickListener { refreshes++ }
        FeedRefreshControls.update(binding, floating = false, pullToRefresh = false)
        assertFalse(binding.swipeRefreshLayout.isEnabled)
        assertFalse(binding.swipeRefreshLayout.isRefreshing)
        assertTrue(binding.refreshIcon.isVisible)
        assertTrue(binding.refreshRootView.isClickable)
        binding.refreshIcon.performClick()
        assertTrue(refreshes == 1)
    }

    @Test
    fun refreshCancellationStaysAvailableWhenTheGestureIsDisabled() {
        val binding = binding()
        binding.refreshProgressContainer.isVisible = true
        FeedRefreshControls.update(binding, floating = false, pullToRefresh = false)
        assertTrue(binding.cancelRefreshButton.isVisible)
        assertFalse(binding.refreshRootView.isClickable)
        assertFalse(binding.swipeRefreshLayout.isEnabled)
    }

    @Test
    fun floatingButtonTakesPrecedenceWithoutChangingTheGestureChoice() {
        val binding = binding()
        FeedRefreshControls.update(binding, floating = true, pullToRefresh = true)
        assertTrue(binding.feedFloatingRefresh.isVisible)
        assertFalse(binding.swipeRefreshLayout.isEnabled)
        assertFalse(binding.refreshIcon.isVisible)
        FeedRefreshControls.update(binding, floating = false, pullToRefresh = true)
        assertTrue(binding.swipeRefreshLayout.isEnabled)
        FeedRefreshControls.update(binding, floating = false, pullToRefresh = false)
        assertFalse(binding.swipeRefreshLayout.isEnabled)
    }
}
