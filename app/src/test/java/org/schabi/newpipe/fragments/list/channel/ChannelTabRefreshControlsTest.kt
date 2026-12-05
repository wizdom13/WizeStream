/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.channel

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentChannelTabBinding

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ChannelTabRefreshControlsTest {
    private fun binding() = FragmentChannelTabBinding.inflate(LayoutInflater.from(ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)))

    @Test
    fun channelListIsTheRefreshChildAndCollapsedHeaderBlocksPull() {
        val binding = binding()
        assertSame(binding.channelTabRefresh, binding.itemsList.parent)
        var ready = true
        var collapsed = false
        ChannelTabRefreshControls.bind(binding.channelTabRefresh, binding.itemsList, { ready }, { collapsed }, {})
        assertFalse(binding.channelTabRefresh.canChildScrollUp())
        collapsed = true
        assertTrue(binding.channelTabRefresh.canChildScrollUp())
        collapsed = false
        ready = false
        assertTrue(binding.channelTabRefresh.canChildScrollUp())
        ChannelTabRefreshControls.unbind(binding.channelTabRefresh)
    }

    @Test
    fun scrolledContentAndAnInactiveOrBusyTabCannotStartAnotherRequest() {
        assertTrue(ChannelTabRefreshControls.blocksRefresh(true, true, false))
        assertTrue(ChannelTabRefreshControls.blocksRefresh(false, false, false))
        assertTrue(ChannelTabRefreshControls.blocksRefresh(true, false, true))
        assertFalse(ChannelTabRefreshControls.blocksRefresh(true, false, false))

        val refresh = binding().channelTabRefresh
        var requests = 0
        refresh.isRefreshing = true
        ChannelTabRefreshControls.requestRefresh(refresh, true) { requests++ }
        assertEquals(0, requests)
        assertFalse(refresh.isRefreshing)
        ChannelTabRefreshControls.requestRefresh(refresh, false) { requests++ }
        assertEquals(1, requests)
    }
}
