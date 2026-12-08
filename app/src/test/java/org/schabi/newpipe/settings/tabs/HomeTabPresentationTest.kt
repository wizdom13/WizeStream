/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import android.app.Application
import android.graphics.Color
import android.graphics.drawable.Drawable
import com.google.android.material.tabs.TabLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeTabPresentationTest {
    @Test
    fun labelsFollowContentIdentityNotOrderIconOrSourceName() {
        val context = RuntimeEnvironment.getApplication()
        val owner = ProfileManager.getActiveProfileId(context)
        val channel = Tab.ChannelTab(0, "https://example.test/channel/a", "Original")
        val same = Tab.ChannelTab(0, "https://example.test/channel/a", "Updated")
        val different = Tab.ChannelTab(0, "https://example.test/channel/b", "Original")
        val feed = Tab.FeedTab()
        try {
            assertEquals(HomeTabPresentation.DisplayMode.DEFAULT, HomeTabPresentation.capture(context, listOf(channel)).mode)
            assertTrue(HomeTabPresentation.saveLabel(context, owner, channel, " My channel "))
            assertEquals("My channel", HomeTabPresentation.customLabel(context, same))
            assertNull(HomeTabPresentation.customLabel(context, different))
            assertEquals(listOf(null, "My channel"), HomeTabPresentation.capture(context, listOf(feed, same)).labels)
            assertEquals("Original", channel.getTabName(context))
            assertNotEquals(
                HomeTabPresentation.identity(Tab.PlaylistTab(7L, "One")),
                HomeTabPresentation.identity(Tab.PlaylistTab(8L, "One"))
            )
            assertTrue(HomeTabPresentation.saveLabel(context, owner, same, ""))
            assertNull(HomeTabPresentation.customLabel(context, channel))
            assertFalse(HomeTabPresentation.saveLabel(context, owner, channel, "a".repeat(61)))
        } finally {
            HomeTabPresentation.clearProfile(context, owner)
        }
    }

    @Test
    fun presentationIsIsolatedAndStaleDialogsCannotWriteAcrossProfiles() {
        val context = RuntimeEnvironment.getApplication()
        val original = ProfileManager.getActiveProfileId(context)
        val tab = Tab.FeedTab()
        val mode = HomeTabPresentation.DisplayMode.ICON_AND_TEXT
        assertTrue(HomeTabPresentation.saveLabel(context, original, tab, "Personal feed"))
        assertTrue(HomeTabPresentation.saveMode(context, original, mode))
        assertTrue(HomeTabPresentation.saveColor(context, original, tab, Color.RED))
        val second = checkNotNull(ProfileManager.createProfile(context, "Home presentation fixture"))
        try {
            assertNull(HomeTabPresentation.customLabel(context, tab))
            assertEquals(HomeTabPresentation.DisplayMode.DEFAULT, HomeTabPresentation.capture(context, listOf(tab)).mode)
            assertFalse(HomeTabPresentation.saveLabel(context, original, tab, "Stale"))
            assertNull(HomeTabPresentation.customColor(context, tab))
            assertFalse(HomeTabPresentation.saveColor(context, original, tab, Color.BLUE))
            assertTrue(HomeTabPresentation.saveColor(context, second.id, tab, Color.GREEN))
            assertTrue(HomeTabPresentation.saveLabel(context, second.id, tab, "Other feed"))
            assertTrue(ProfileManager.setActiveProfile(context, original))
            assertEquals("Personal feed", HomeTabPresentation.customLabel(context, tab))
            assertEquals(Color.RED, HomeTabPresentation.customColor(context, tab))
            assertEquals(mode, HomeTabPresentation.capture(context, listOf(tab)).mode)
            TabsManager.getManager(context).resetTabs()
            assertNull(HomeTabPresentation.customLabel(context, tab))
            assertEquals(HomeTabPresentation.DisplayMode.DEFAULT, HomeTabPresentation.capture(context, listOf(tab)).mode)
            assertTrue(ProfileManager.setActiveProfile(context, second.id))
            assertEquals("Other feed", HomeTabPresentation.customLabel(context, tab))
            assertEquals(Color.GREEN, HomeTabPresentation.customColor(context, tab))
        } finally {
            ProfileManager.setActiveProfile(context, original)
            HomeTabPresentation.clearProfile(context, original)
            ProfileManager.deleteProfile(context, second.id)
        }
    }

    @Test
    fun colorsFollowStableIdentityAndResetWithoutChangingNames() {
        val context = RuntimeEnvironment.getApplication()
        val owner = ProfileManager.getActiveProfileId(context)
        val channel = Tab.ChannelTab(0, "https://example.test/channel/a", "Original")
        val renamed = Tab.ChannelTab(0, "https://example.test/channel/a", "New title")
        val other = Tab.ChannelTab(0, "https://example.test/channel/b", "Original")
        try {
            assertTrue(HomeTabPresentation.saveColor(context, owner, channel, Color.BLUE))
            assertEquals(Color.BLUE, HomeTabPresentation.customColor(context, renamed))
            assertEquals(listOf(null, Color.BLUE), HomeTabPresentation.capture(context, listOf(other, renamed)).colors)
            assertFalse(HomeTabPresentation.saveColor(context, owner, channel, Color.TRANSPARENT))
            assertTrue(HomeTabPresentation.saveColor(context, owner, renamed, null))
            assertNull(HomeTabPresentation.customColor(context, channel))
            assertTrue(HomeTabPresentation.saveColor(context, owner, channel, Color.RED))
            HomeTabPresentation.resetActiveProfile(context)
            assertNull(HomeTabPresentation.customColor(context, channel))
            assertEquals("Original", channel.getTabName(context))
        } finally {
            HomeTabPresentation.clearProfile(context, owner)
        }
    }

    @Test
    fun textOnlyAndIconWithTextKeepAccessibleLabelsAndCanRestoreIcons() {
        val tab = mock(TabLayout.Tab::class.java)
        HomeTabTooltipBinder.bind(tab, "Custom", R.drawable.ic_tv, HomeTabPresentation.DisplayMode.TEXT_ONLY)
        verify(tab).setText("Custom")
        verify(tab).setContentDescription("Custom")
        verify(tab).setTabLabelVisibility(TabLayout.TAB_LABEL_VISIBILITY_LABELED)
        verify(tab).setIcon(null as Drawable?)
        HomeTabTooltipBinder.bind(tab, "Restored", R.drawable.ic_tv, HomeTabPresentation.DisplayMode.ICON_AND_TEXT)
        verify(tab).setIcon(R.drawable.ic_tv)
        verify(tab).setContentDescription("Restored")
    }
}
