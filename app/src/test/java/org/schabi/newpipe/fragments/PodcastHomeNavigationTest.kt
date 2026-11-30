/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Looper
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.fragments.list.kiosk.DefaultKioskFragment
import org.schabi.newpipe.local.subscription.PodcastUrlDialogTest
import org.schabi.newpipe.local.subscription.SubscriptionFragment
import org.schabi.newpipe.settings.tabs.Tab
import org.schabi.newpipe.settings.tabs.TabsManager
import org.schabi.newpipe.util.ServiceHelper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PodcastHomeNavigationTest {
    private lateinit var host: ActivityController<PodcastUrlDialogTest.Host>
    private val activity get() = host.get()
    private lateinit var tabsManager: TabsManager

    @Before
    fun setUp() {
        host = Robolectric.buildActivity(PodcastUrlDialogTest.Host::class.java).setup().visible()
        ServiceHelper.setSelectedServiceId(activity, ServiceList.YouTube.serviceId)
        tabsManager = TabsManager.getManager(activity)
    }

    @After
    fun tearDown() {
        tabsManager.unsetSavedTabsListener()
        host.pause().stop().destroy()
    }

    @Test
    fun changingToPodcastsReplacesDefaultDiscoveryWithSubscriptionsAndDiscardsOldPagerState() {
        val tab = Tab.DefaultKioskTab()
        val tabs = listOf<Tab>(tab)
        val old = adapter(tabs)
        assertTrue(old.getItem(0) is DefaultKioskFragment)
        val state = old.saveState() as Bundle
        val stale = Fragment()
        activity.supportFragmentManager.beginTransaction().add(stale, "saved_discovery").commitNow()
        activity.supportFragmentManager.putFragment(state, "f0", stale)
        var changed = 0
        tabsManager.setSavedTabsListener { changed++ }

        ServiceHelper.setSelectedServiceId(activity, ServiceList.Podcasts.serviceId)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(changed > 0)
        assertFalse(old.sameTabs(tabs))
        val podcasts = adapter(tabs)
        assertTrue(podcasts.getItem(0) is SubscriptionFragment)
        assertEquals(activity.getString(R.string.channel_tab_podcasts), tab.getTabName(activity))
        assertEquals(R.drawable.ic_podcasts, tab.getTabIconRes(activity))
        podcasts.restoreState(state, javaClass.classLoader)
        activity.supportFragmentManager.executePendingTransactions()
        assertFalse(stale.isAdded)

        ServiceHelper.setSelectedServiceId(activity, ServiceList.YouTube.serviceId)
        assertFalse(podcasts.sameTabs(tabs))
        assertTrue(adapter(tabs).getItem(0) is DefaultKioskFragment)
    }

    @Test
    fun changingServiceDoesNotRebuildAnUnrelatedSubscriptionsTab() {
        val tabs = listOf<Tab>(Tab.SubscriptionsTab())
        val original = adapter(tabs)
        ServiceHelper.setSelectedServiceId(activity, ServiceList.Podcasts.serviceId)
        assertTrue(original.sameTabs(tabs))
    }

    private fun adapter(tabs: List<Tab>): MainFragment.SelectedTabsPagerAdapter = MainFragment.SelectedTabsPagerAdapter::class.java
        .getDeclaredConstructor(Context::class.java, FragmentManager::class.java, List::class.java)
        .apply { isAccessible = true }
        .newInstance(activity, activity.supportFragmentManager, tabs)
}
