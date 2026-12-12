/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentFeedBinding

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FeedHeaderBehaviorTest {
    @Test
    fun onlyTheEnabledFeedPullAtTheTopGetsPriorityOverHeaderExpansion() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)
        val binding = FragmentFeedBinding.inflate(LayoutInflater.from(context))
        val swipe = binding.swipeRefreshLayout
        val params = binding.feedHeader.layoutParams as CoordinatorLayout.LayoutParams
        assertTrue(params.behavior is FeedHeaderBehavior)

        var canScrollUp = false
        swipe.setOnChildScrollUpCallback { _, _ -> canScrollUp }
        swipe.isEnabled = true
        assertTrue(FeedHeaderBehavior.prioritizePull(swipe, -40, ViewCompat.TYPE_TOUCH))
        assertFalse(FeedHeaderBehavior.prioritizePull(swipe, 40, ViewCompat.TYPE_TOUCH))
        assertFalse(FeedHeaderBehavior.prioritizePull(swipe, 0, ViewCompat.TYPE_TOUCH))
        assertFalse(FeedHeaderBehavior.prioritizePull(swipe, -40, ViewCompat.TYPE_NON_TOUCH))
        assertFalse(FeedHeaderBehavior.prioritizePull(View(context), -40, ViewCompat.TYPE_TOUCH))

        canScrollUp = true
        assertFalse(FeedHeaderBehavior.prioritizePull(swipe, -40, ViewCompat.TYPE_TOUCH))
        canScrollUp = false
        swipe.isRefreshing = true
        assertFalse(FeedHeaderBehavior.prioritizePull(swipe, -40, ViewCompat.TYPE_TOUCH))
        swipe.isRefreshing = false
        swipe.isEnabled = false
        assertFalse(FeedHeaderBehavior.prioritizePull(swipe, -40, ViewCompat.TYPE_TOUCH))
    }
}
