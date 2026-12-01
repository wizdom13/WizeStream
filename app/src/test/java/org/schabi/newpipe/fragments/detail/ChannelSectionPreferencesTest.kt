/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.content.Context
import androidx.preference.PreferenceManager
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.fragments.detail.ChannelSectionPreferences.Choice
import org.schabi.newpipe.fragments.detail.ChannelSectionPreferences.Section
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ChannelSectionPreferencesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val profile = ProfileManager.DEFAULT_PROFILE_ID
    private val channel = ChannelSectionPreferences.Channel(0, "https://www.youtube.com/channel/UC_fixture")
    private val video = "https://www.youtube.com/watch?v=fixture"

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
        context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        KidsMode.lock()
        assertEquals(profile, ProfileManager.getActiveProfileId(context))
    }

    @After
    fun tearDown() = KidsMode.lock()

    @Test
    fun inheritanceFollowsGlobalDefaultAndCanBeRestoredWithoutAnOverride() {
        for (default in listOf(false, true)) {
            assertEquals(default, visible(Section.COMMENTS, default))
            assertEquals(default, visible(Section.RELATED, default))
        }
        assertTrue(ChannelSectionPreferences.save(context, profile, channel, Choice.HIDE, Choice.SHOW))
        assertFalse(visible(Section.COMMENTS, true))
        assertTrue(visible(Section.RELATED, false))
        assertTrue(ChannelSectionPreferences.save(context, profile, channel, Choice.INHERIT, Choice.INHERIT))
        assertFalse(prefs.contains(ChannelSectionPreferences.key(profile, channel, Section.COMMENTS)))
        assertTrue(visible(Section.COMMENTS, true))
        assertFalse(visible(Section.RELATED, false))
    }

    @Test
    fun choicesAreIsolatedByExactServiceChannelAndProfile() {
        assertTrue(ChannelSectionPreferences.save(context, profile, channel, Choice.HIDE, Choice.HIDE))
        assertEquals(Choice.INHERIT, ChannelSectionPreferences.read(context, profile, channel.copy(serviceId = 1), Section.COMMENTS))
        assertEquals(Choice.INHERIT, ChannelSectionPreferences.read(context, profile, channel.copy(url = "${channel.url}/other"), Section.COMMENTS))

        val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
        assertTrue(visible(Section.COMMENTS, true))
        assertFalse(ChannelSectionPreferences.save(context, profile, channel, Choice.SHOW, Choice.SHOW))
        assertTrue(ChannelSectionPreferences.save(context, other.id, channel, Choice.SHOW, Choice.INHERIT))
        assertTrue(visible(Section.COMMENTS, false))
        assertTrue(ProfileManager.setActiveProfile(context, profile))
        assertFalse(visible(Section.COMMENTS, true))
        ChannelSectionPreferences.clearProfile(context, other.id)
        assertEquals(Choice.INHERIT, ChannelSectionPreferences.read(context, other.id, channel, Section.COMMENTS))
        assertEquals(Choice.HIDE, ChannelSectionPreferences.read(context, profile, channel, Section.COMMENTS))
    }

    @Test
    fun staleStreamInfoCannotApplyAnotherChannelsChoiceDuringNavigation() {
        assertTrue(ChannelSectionPreferences.save(context, profile, channel, Choice.HIDE, Choice.HIDE))
        val oldInfo = info()
        val nextVideo = "$video-next"
        assertTrue(ChannelSectionPreferences.visible(context, Section.COMMENTS, oldInfo, 0, nextVideo, null, true))
        val matchingItem = StreamInfoItem(0, nextVideo, "Next", StreamType.VIDEO_STREAM).apply { uploaderUrl = channel.url }
        val queue = SinglePlayQueue(matchingItem)
        try {
            assertFalse(ChannelSectionPreferences.visible(context, Section.COMMENTS, oldInfo, 0, nextVideo, queue, true))
            assertTrue(ChannelSectionPreferences.visible(context, Section.COMMENTS, oldInfo, 1, nextVideo, queue, true))
            assertTrue(ChannelSectionPreferences.visible(context, Section.COMMENTS, oldInfo, 0, "$nextVideo-other", queue, true))
        } finally {
            queue.dispose()
        }
    }

    @Test
    fun canonicalAndOriginalVideoUrlsResolveTheSameCurrentChannel() {
        assertTrue(ChannelSectionPreferences.save(context, profile, channel, Choice.HIDE, Choice.HIDE))
        val info = info().apply { doReturn("https://youtu.be/fixture").`when`(this).originalUrl }
        assertFalse(ChannelSectionPreferences.visible(context, Section.COMMENTS, info, 0, video, null, true))
        assertFalse(ChannelSectionPreferences.visible(context, Section.COMMENTS, info, 0, info.originalUrl, null, true))
        assertTrue(ChannelSectionPreferences.visible(context, Section.COMMENTS, info, 1, video, null, true))
    }

    @Test
    fun onlyChangesForTheDisplayedProfileAndChannelInvalidateSections() {
        val key = ChannelSectionPreferences.key(profile, channel, Section.COMMENTS)
        val info = info()
        fun affects(value: String?) = ChannelSectionPreferences.affects(context, value, info, 0, video, null)
        assertTrue(affects(key))
        assertTrue(affects(ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY))
        assertTrue(affects(null))
        assertFalse(affects("unrelated_setting"))
        assertFalse(affects(ChannelSectionPreferences.key(profile, channel.copy(serviceId = 1), Section.RELATED)))
        assertFalse(affects(ChannelSectionPreferences.key(profile, channel.copy(url = "other"), Section.RELATED)))
        ProfileManager.createProfile(context, "Other")
        assertFalse(affects(key))
    }

    @Test
    fun videoChannelChoicesOverrideAccountChoicesIndependentlyBeforeContentDefaults() {
        val serviceId = ServiceList.PeerTube.serviceId
        val account = ChannelSectionPreferences.Channel(serviceId, "https://peertube.example/accounts/publisher")
        val videoChannel = ChannelSectionPreferences.Channel(serviceId, "https://peertube.example/video-channels/programme")
        val peerVideo = "https://peertube.example/w/fixture"
        val info = info(serviceId, account.url, videoChannel.url, peerVideo)
        fun visible(section: Section, default: Boolean) = ChannelSectionPreferences.visible(context, section, info, serviceId, peerVideo, null, default)
        assertFalse(visible(Section.COMMENTS, false))
        assertTrue(visible(Section.RELATED, true))

        assertTrue(ChannelSectionPreferences.save(context, profile, account, Choice.HIDE, Choice.SHOW))
        assertFalse(visible(Section.COMMENTS, true))
        assertTrue(visible(Section.RELATED, false))
        assertTrue(ChannelSectionPreferences.save(context, profile, videoChannel, Choice.SHOW, Choice.INHERIT))
        assertTrue(visible(Section.COMMENTS, false))
        assertTrue(visible(Section.RELATED, false))
        assertTrue(ChannelSectionPreferences.save(context, profile, videoChannel, Choice.INHERIT, Choice.HIDE))
        assertFalse(visible(Section.COMMENTS, true))
        assertFalse(visible(Section.RELATED, true))

        assertTrue(ChannelSectionPreferences.save(context, profile, account, Choice.INHERIT, Choice.INHERIT))
        assertTrue(visible(Section.COMMENTS, true))
        assertFalse(visible(Section.RELATED, true))
        assertTrue(ChannelSectionPreferences.save(context, profile, videoChannel, Choice.INHERIT, Choice.INHERIT))
        assertFalse(visible(Section.COMMENTS, false))
        assertTrue(visible(Section.RELATED, true))
    }

    @Test
    fun bothVideoChannelAndParentAccountChangesInvalidateTheirDisplayedVideoOnly() {
        val serviceId = ServiceList.PeerTube.serviceId
        val account = ChannelSectionPreferences.Channel(serviceId, "https://peertube.example/accounts/publisher")
        val videoChannel = ChannelSectionPreferences.Channel(serviceId, "https://peertube.example/video-channels/programme")
        val peerVideo = "https://peertube.example/w/fixture"
        val info = info(serviceId, account.url, videoChannel.url, peerVideo)
        fun affects(target: ChannelSectionPreferences.Channel, displayedUrl: String = peerVideo) = ChannelSectionPreferences.affects(context, ChannelSectionPreferences.key(profile, target, Section.COMMENTS), info, serviceId, displayedUrl, null)
        assertTrue(affects(videoChannel))
        assertTrue(affects(account))
        assertFalse(affects(videoChannel.copy(url = "${videoChannel.url}-other")))
        assertFalse(affects(account.copy(serviceId = 0)))
        assertFalse(affects(videoChannel, "$peerVideo-other"))
        assertFalse(affects(account, "$peerVideo-other"))
        ProfileManager.createProfile(context, "Other")
        assertFalse(affects(videoChannel))
        assertFalse(affects(account))
    }

    @Test
    fun invalidIdentityAndMalformedStoredChoicesUseGlobalDefault() {
        assertNull(ChannelSectionPreferences.channel(-1, channel.url))
        assertNull(ChannelSectionPreferences.channel(0, " "))
        assertNull(ChannelSectionPreferences.channel(0, "channel\nother"))
        assertNull(ChannelSectionPreferences.channel(0, "x".repeat(8193)))
        assertFalse(ChannelSectionPreferences.save(context, profile, channel.copy(url = " "), Choice.HIDE, Choice.HIDE))
        val key = ChannelSectionPreferences.key(profile, channel, Section.COMMENTS)
        prefs.edit().putString(key, "unsupported").commit()
        assertTrue(visible(Section.COMMENTS, true))
        prefs.edit().putInt(key, 2).commit()
        assertFalse(visible(Section.COMMENTS, false))
    }

    @Test
    fun lockedKidsProfileCannotChangeParentConfiguredSections() {
        assertTrue(ChannelSectionPreferences.save(context, profile, channel, Choice.HIDE, Choice.HIDE))
        assertTrue(KidsMode.setPin(context, "1234"))
        KidsMode.grantParentAccess()
        assertTrue(KidsMode.setEnabled(context, profile, true))
        KidsMode.lock()
        assertFalse(ChannelSectionPreferences.save(context, profile, channel, Choice.SHOW, Choice.SHOW))
        assertFalse(visible(Section.COMMENTS, true))
        assertFalse(visible(Section.RELATED, true))
    }

    private fun visible(section: Section, default: Boolean) = ChannelSectionPreferences.visible(context, section, info(), 0, video, null, default)

    private fun info(serviceId: Int = 0, uploaderUrl: String = channel.url, subChannelUrl: String? = null, url: String = video) = mock(StreamInfo::class.java).apply {
        doReturn(serviceId).`when`(this).serviceId
        doReturn(url).`when`(this).url
        doReturn(url).`when`(this).originalUrl
        doReturn(uploaderUrl).`when`(this).uploaderUrl
        doReturn(subChannelUrl).`when`(this).subChannelUrl
    }
}
