/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import android.app.Application
import android.view.View
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class KioskPullToRefreshTest {
    @Test
    fun onlyAnIdleKioskAtTheTopAllowsPullToRefresh() {
        val context = RuntimeEnvironment.getApplication()
        val swipe = SwipeRefreshLayout(context).apply { id = R.id.kiosk_swipe_refresh }
        var scrolled = false
        var eligible = true
        val list = object : RecyclerView(context) {
            override fun canScrollVertically(direction: Int): Boolean = direction < 0 && scrolled
        }
        swipe.addView(list)
        KioskPullToRefresh.bind(swipe, list, { eligible }, {})
        assertFalse(swipe.canChildScrollUp())
        scrolled = true
        assertTrue(swipe.canChildScrollUp())
        scrolled = false
        eligible = false
        assertTrue(swipe.canChildScrollUp())
        eligible = true
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val key = context.getString(R.string.feed_pull_to_refresh_key)
        prefs.edit().putBoolean(key, false).commit()
        assertTrue(swipe.canChildScrollUp())
        prefs.edit().putBoolean(key, true).commit()
        assertFalse(swipe.canChildScrollUp())
        KioskPullToRefresh.unbind(swipe)
    }

    @Test
    fun refreshRequestsRespectEligibilityAndStopRejectedIndicators() {
        val swipe = SwipeRefreshLayout(RuntimeEnvironment.getApplication()).apply {
            id = R.id.kiosk_swipe_refresh
            addView(View(context))
        }
        var requests = 0
        swipe.isRefreshing = true
        KioskPullToRefresh.request(swipe, { false }, { requests++ })
        assertEquals(0, requests)
        assertFalse(swipe.isRefreshing)
        KioskPullToRefresh.request(swipe, { true }, { requests++ })
        assertEquals(1, requests)
        swipe.isRefreshing = true
        KioskPullToRefresh.finish(swipe)
        assertFalse(swipe.isRefreshing)
    }
}
