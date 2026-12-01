/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.list.channel

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.menu.MenuBuilder
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.fragments.detail.ChannelSectionDialog
import org.schabi.newpipe.fragments.detail.ChannelSectionPreferences
import org.schabi.newpipe.fragments.detail.ChannelSectionPreferences.Choice
import org.schabi.newpipe.fragments.detail.ChannelSectionPreferences.Section
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ChannelSectionMenuTest {
    private lateinit var host: ActivityController<AppCompatActivity>
    private lateinit var activity: AppCompatActivity
    private lateinit var fragment: ChannelPage
    private lateinit var helper: ChannelSectionMenu
    private val profile = ProfileManager.DEFAULT_PROFILE_ID
    private val channel = ChannelSectionPreferences.Channel(0, "https://www.youtube.com/channel/UC_fixture")

    @Before
    fun setUp() {
        host = Robolectric.buildActivity(AppCompatActivity::class.java)
        activity = host.get()
        PreferenceManager.getDefaultSharedPreferences(activity).edit().clear().commit()
        ProfileManager.getActiveProfileId(activity)
        activity.setTheme(R.style.LightTheme)
        host.setup()
        fragment = ChannelPage()
        activity.supportFragmentManager.beginTransaction().add(android.R.id.content, fragment).commitNow()
        helper = ChannelSectionMenu.attach(fragment)
    }

    @After
    fun tearDown() {
        ShadowDialog.getLatestDialog()?.dismiss()
        host.pause().stop().destroy()
    }

    @Test
    fun channelMenuEditsBothSectionsAndRestoresSavedChoices() {
        val item = menu().findItem(R.id.menu_item_channel_sections)
        assertFalse(item.isVisible)
        bind()
        assertTrue(item.isVisible)
        assertTrue(helper.onMenuItemSelected(item))
        val dialog = latestDialog()
        assertEquals(activity.getString(R.string.channel_sections_inherit), input(dialog, R.id.channel_comments_visibility).text.toString())
        choose(dialog, R.id.channel_comments_visibility, Choice.HIDE)
        choose(dialog, R.id.channel_related_visibility, Choice.SHOW)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(dialog.isShowing)
        assertEquals(Choice.HIDE, ChannelSectionPreferences.read(activity, profile, channel, Section.COMMENTS))
        assertEquals(Choice.SHOW, ChannelSectionPreferences.read(activity, profile, channel, Section.RELATED))

        helper.onMenuItemSelected(item)
        val reopened = latestDialog()
        assertEquals(activity.getString(R.string.channel_sections_hide), input(reopened, R.id.channel_comments_visibility).text.toString())
        assertEquals(activity.getString(R.string.channel_sections_show), input(reopened, R.id.channel_related_visibility).text.toString())
        choose(reopened, R.id.channel_comments_visibility, Choice.INHERIT)
        choose(reopened, R.id.channel_related_visibility, Choice.INHERIT)
        reopened.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(reopened.isShowing)
        assertEquals(Choice.INHERIT, ChannelSectionPreferences.read(activity, profile, channel, Section.COMMENTS))
        assertEquals(Choice.INHERIT, ChannelSectionPreferences.read(activity, profile, channel, Section.RELATED))
    }

    @Test
    fun cancelAndStaleProfileSaveLeaveBothProfilesUnchanged() {
        val cancelled = requireNotNull(ChannelSectionDialog.show(activity, channel, "Fixture"))
        choose(cancelled, R.id.channel_comments_visibility, Choice.HIDE)
        cancelled.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(cancelled.isShowing)
        assertEquals(Choice.INHERIT, ChannelSectionPreferences.read(activity, profile, channel, Section.COMMENTS))

        val stale = requireNotNull(ChannelSectionDialog.show(activity, channel, "Fixture"))
        choose(stale, R.id.channel_comments_visibility, Choice.HIDE)
        val other = requireNotNull(ProfileManager.createProfile(activity, "Other"))
        stale.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(stale.isShowing)
        assertEquals(Choice.INHERIT, ChannelSectionPreferences.read(activity, profile, channel, Section.COMMENTS))
        assertEquals(Choice.INHERIT, ChannelSectionPreferences.read(activity, other.id, channel, Section.COMMENTS))
    }

    @Test
    fun profileSwitchDismissesDialogAndHidesTheOldChannelsAction() {
        bind()
        val item = menu().findItem(R.id.menu_item_channel_sections)
        helper.onMenuItemSelected(item)
        val dialog = latestDialog()
        ProfileManager.createProfile(activity, "Other")
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(dialog.isShowing)
        assertFalse(item.isVisible)
        helper.onMenuItemSelected(item)
        assertFalse(dialog.isShowing)
    }

    @Test
    fun changingChannelOrDestroyingItsViewClosesItsDialog() {
        bind()
        val item = menu().findItem(R.id.menu_item_channel_sections)
        helper.onMenuItemSelected(item)
        val first = latestDialog()
        bind("${channel.url}-other")
        assertFalse(first.isShowing)
        helper.onMenuItemSelected(item)
        val second = latestDialog()
        activity.supportFragmentManager.beginTransaction().remove(fragment).commitNow()
        assertFalse(second.isShowing)
        assertNull(menu().findItem(R.id.menu_item_channel_sections))
    }

    private fun bind(url: String = channel.url) = helper.bind(
        mock(ChannelInfo::class.java).apply {
            doReturn(channel.serviceId).`when`(this).serviceId
            doReturn(url).`when`(this).url
            doReturn("Fixture").`when`(this).name
        }
    )

    private fun menu() = MenuBuilder(activity).also { activity.onCreatePanelMenu(Window.FEATURE_OPTIONS_PANEL, it) }

    private fun latestDialog() = (ShadowDialog.getLatestDialog() as AlertDialog).also { assertTrue(it.isShowing) }

    private fun input(dialog: AlertDialog, id: Int) = requireNotNull(dialog.findViewById<MaterialAutoCompleteTextView>(id))

    private fun choose(dialog: AlertDialog, id: Int, choice: Choice) {
        requireNotNull(input(dialog, id).onItemClickListener).onItemClick(null, null, choice.ordinal, choice.ordinal.toLong())
    }

    class ChannelPage : Fragment() {
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View = FrameLayout(requireContext())
    }
}
