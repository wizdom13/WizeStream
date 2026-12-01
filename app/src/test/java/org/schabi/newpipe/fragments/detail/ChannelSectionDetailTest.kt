/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import androidx.viewpager.widget.PagerAdapter
import com.google.android.material.navigation.NavigationBarView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.withSettings
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService.ServiceInfo.MediaCapability.COMMENTS
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.fragments.detail.ChannelSectionPreferences.Choice
import org.schabi.newpipe.fragments.detail.VideoDetailNavigationMapper.COMMENTS_TAB_TAG
import org.schabi.newpipe.fragments.detail.VideoDetailNavigationMapper.RELATED_TAB_TAG
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h800dp-port")
class ChannelSectionDetailTest {
    private lateinit var host: ActivityController<AppCompatActivity>
    private lateinit var activity: AppCompatActivity
    private lateinit var binding: FragmentVideoDetailBinding
    private lateinit var fragment: VideoDetailFragment
    private lateinit var adapter: TabAdapter
    private lateinit var navigation: NavigationBarView
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(activity)
    private val profile = ProfileManager.DEFAULT_PROFILE_ID
    private val channel = ChannelSectionPreferences.Channel(0, "https://www.youtube.com/channel/UC_fixture")
    private val video = "https://www.youtube.com/watch?v=fixture"

    @Before
    fun setUp() {
        host = Robolectric.buildActivity(AppCompatActivity::class.java)
        activity = host.get()
        prefs.edit().clear().commit()
        ProfileManager.getActiveProfileId(activity)
        activity.setTheme(R.style.LightTheme)
        host.setup()
        binding = FragmentVideoDetailBinding.inflate(LayoutInflater.from(activity))
        bindDetail()
    }

    @After
    fun tearDown() {
        listener?.let(prefs::unregisterOnSharedPreferenceChangeListener)
        host.pause().stop().destroy()
    }

    @Test
    fun hiddenSectionsLeaveBothNavigationAndSwipeDestinationsAndOtherChannelsKeepDefaults() {
        display(info())
        assertDestinations(comments = true, related = true)
        val removedComments = adapter.getItem(adapter.getItemPositionByTitle(COMMENTS_TAB_TAG))
        val removedRelated = adapter.getItem(adapter.getItemPositionByTitle(RELATED_TAB_TAG))
        assertTrue(ChannelSectionPreferences.save(activity, profile, channel, Choice.HIDE, Choice.HIDE))
        updateTabs(info())
        assertDestinations(comments = false, related = false)
        assertEquals(PagerAdapter.POSITION_NONE, adapter.getItemPosition(removedComments))
        assertEquals(PagerAdapter.POSITION_NONE, adapter.getItemPosition(removedRelated))

        display(info(url = "$video-other", channelUrl = "${channel.url}-other"))
        assertDestinations(comments = true, related = true)
    }

    @Test
    fun metadataAppliesExplicitShowOverDisabledGlobalSettings() {
        field("showComments", false)
        field("showRelatedItems", false)
        assertTrue(ChannelSectionPreferences.save(activity, profile, channel, Choice.SHOW, Choice.SHOW))
        field("serviceId", 0)
        field("url", video)
        invoke("initTabs")
        assertDestinations(comments = false, related = false)
        field("currentInfo", info())
        updateTabs(info())
        assertDestinations(comments = true, related = true)
    }

    @Test
    fun activePreferenceChangesRefreshOnlyTheDisplayedChannelAndProfile() {
        display(info())
        doReturn(true).`when`(fragment).isResumed
        listener = fieldValue("preferenceChangeListener") as SharedPreferences.OnSharedPreferenceChangeListener
        prefs.registerOnSharedPreferenceChangeListener(requireNotNull(listener))
        val comments = adapter.getItem(adapter.getItemPositionByTitle(COMMENTS_TAB_TAG))
        assertTrue(ChannelSectionPreferences.save(activity, profile, channel.copy(url = "${channel.url}-other"), Choice.HIDE, Choice.HIDE))
        shadowOf(Looper.getMainLooper()).idle()
        assertSame(comments, adapter.getItem(adapter.getItemPositionByTitle(COMMENTS_TAB_TAG)))

        assertTrue(ChannelSectionPreferences.save(activity, profile, channel, Choice.HIDE, Choice.HIDE))
        shadowOf(Looper.getMainLooper()).idle()
        assertDestinations(comments = false, related = false)
        ProfileManager.createProfile(activity, "Other")
        shadowOf(Looper.getMainLooper()).idle()
        assertDestinations(comments = true, related = true)
        prefs.edit().putBoolean(activity.getString(R.string.show_comments_key), false).apply()
        shadowOf(Looper.getMainLooper()).idle()
        assertDestinations(comments = false, related = true)
    }

    @Test
    fun peerTubeVideoChannelAndParentAccountChoicesUpdateTheActualDestinations() {
        val serviceId = ServiceList.PeerTube.serviceId
        val account = ChannelSectionPreferences.Channel(serviceId, "https://peertube.example/accounts/publisher")
        val videoChannel = ChannelSectionPreferences.Channel(serviceId, "https://peertube.example/video-channels/programme")
        assertTrue(ChannelSectionPreferences.save(activity, profile, account, Choice.HIDE, Choice.SHOW))
        assertTrue(ChannelSectionPreferences.save(activity, profile, videoChannel, Choice.SHOW, Choice.HIDE))
        display(info(serviceId = serviceId, url = "https://peertube.example/w/fixture", channelUrl = account.url, subChannelUrl = videoChannel.url))
        assertDestinations(comments = true, related = false)

        doReturn(true).`when`(fragment).isResumed
        listener = fieldValue("preferenceChangeListener") as SharedPreferences.OnSharedPreferenceChangeListener
        prefs.registerOnSharedPreferenceChangeListener(requireNotNull(listener))
        assertTrue(ChannelSectionPreferences.save(activity, profile, videoChannel, Choice.INHERIT, Choice.INHERIT))
        shadowOf(Looper.getMainLooper()).idle()
        assertDestinations(comments = false, related = true)
        assertTrue(ChannelSectionPreferences.save(activity, profile, account, Choice.SHOW, Choice.HIDE))
        shadowOf(Looper.getMainLooper()).idle()
        assertDestinations(comments = true, related = false)
    }

    @Test
    fun explicitShowDoesNotCreateUnsupportedProviderComments() {
        val service = ServiceList.MediaCCC
        assertFalse(service.serviceInfo.mediaCapabilities.contains(COMMENTS))
        assertTrue(ChannelSectionPreferences.save(activity, profile, channel.copy(serviceId = service.serviceId), Choice.SHOW, Choice.INHERIT))
        display(info(serviceId = service.serviceId))
        assertDestinations(comments = false, related = true)
    }

    @Test
    @Config(qualifiers = "w1000dp-h700dp-land")
    fun hiddenRecommendationsRemoveTheWideSidebarFragment() {
        val owner = SidebarHost()
        activity.supportFragmentManager.beginTransaction().add(android.R.id.content, owner).commitNow()
        binding = FragmentVideoDetailBinding.bind(owner.requireView())
        bindDetail()
        doReturn(owner.childFragmentManager).`when`(fragment).childFragmentManager
        val sidebar = requireNotNull(binding.relatedItemsLayout)
        val oldRecommendations = Fragment()
        owner.childFragmentManager.beginTransaction().add(sidebar.id, oldRecommendations).commitNow()
        sidebar.visibility = View.VISIBLE
        assertTrue(ChannelSectionPreferences.save(activity, profile, channel, Choice.INHERIT, Choice.HIDE))
        display(info())
        owner.childFragmentManager.executePendingTransactions()
        assertEquals(View.GONE, sidebar.visibility)
        assertNull(owner.childFragmentManager.findFragmentById(sidebar.id))
        assertDestinations(comments = true, related = false)
    }

    private fun bindDetail() {
        // Construct the mock itself so its preference listener captures this exact fragment.
        fragment = mock(VideoDetailFragment::class.java, withSettings().useConstructor().defaultAnswer(CALLS_REAL_METHODS))
        doReturn(activity).`when`(fragment).requireContext()
        doReturn(activity).`when`(fragment).requireActivity()
        doReturn(activity.resources).`when`(fragment).resources
        doReturn(activity.supportFragmentManager).`when`(fragment).childFragmentManager
        adapter = TabAdapter(activity.supportFragmentManager)
        navigation = binding.root.findViewById(R.id.detail_navigation)
        field("activity", activity)
        field("binding", binding)
        field("detailNavigation", navigation)
        field("pageAdapter", adapter)
        field("showComments", true)
        field("showRelatedItems", true)
        field("showDescription", true)
    }

    private fun display(info: StreamInfo) {
        field("serviceId", info.serviceId)
        field("url", info.url)
        field("currentInfo", info)
        invoke("initTabs")
        updateTabs(info)
    }

    private fun updateTabs(info: StreamInfo) = VideoDetailFragment::class.java.getDeclaredMethod("updateTabs", StreamInfo::class.java).apply { isAccessible = true }.invoke(fragment, info)

    private fun assertDestinations(comments: Boolean, related: Boolean) {
        assertEquals(comments, adapter.getItemPositionByTitle(COMMENTS_TAB_TAG) >= 0)
        assertEquals(related, adapter.getItemPositionByTitle(RELATED_TAB_TAG) >= 0)
        assertEquals(comments, navigation.menu.findItem(R.id.video_detail_navigation_comments).isVisible)
        assertEquals(related, navigation.menu.findItem(R.id.video_detail_navigation_related).isVisible)
    }

    private fun info(serviceId: Int = 0, url: String = video, channelUrl: String = channel.url, subChannelUrl: String? = null) = mock(StreamInfo::class.java).apply {
        doReturn(serviceId).`when`(this).serviceId
        doReturn(url).`when`(this).url
        doReturn(url).`when`(this).originalUrl
        doReturn(channelUrl).`when`(this).uploaderUrl
        doReturn(subChannelUrl).`when`(this).subChannelUrl
        doReturn("Fixture").`when`(this).name
        doReturn("fixture").`when`(this).id
        doReturn(StreamType.VIDEO_STREAM).`when`(this).streamType
    }

    private fun invoke(name: String) = VideoDetailFragment::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(fragment)

    private fun field(name: String, value: Any?) = findField(name).set(fragment, value)

    private fun fieldValue(name: String): Any? = findField(name).get(fragment)

    private fun findField(name: String): java.lang.reflect.Field {
        var type: Class<*>? = VideoDetailFragment::class.java
        while (type != null) {
            try {
                return type.getDeclaredField(name).apply { isAccessible = true }
            } catch (_: NoSuchFieldException) {
                type = type.superclass
            }
        }
        error("Missing field $name")
    }

    class SidebarHost : Fragment() {
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View = FragmentVideoDetailBinding.inflate(inflater, container, false).root
    }
}
