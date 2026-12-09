/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.search

import android.app.Application
import android.os.Bundle
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ServiceHelper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SearchFilterMemorySessionTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val profile = ProfileManager.DEFAULT_PROFILE_ID
    private val youtube get() = ServiceList.YouTube
    private val store get() = RememberedSearchFilters(context, profile, youtube.serviceId, false)

    @Before
    fun setUp() {
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        ServiceHelper.setSelectedServiceId(context, youtube.serviceId)
        RememberedSearchFilters.setEnabled(context, profile, true)
    }

    @Test
    fun newScreenRestoresAllAppliedChoicesOnceAndBackStackRecreationKeepsItsState() {
        store.save(youtube, RememberedSearchFilters.State("videos", after = "1 month", order = 1, minimum = 3600, downloadedOnly = true))
        val fragment = SearchFragment.getInstance(youtube.serviceId, "")
        val session = SearchFilterMemorySession(context, fragment)
        session.restore(fragment, youtube, false)
        assertEquals(listOf("videos"), fragment.contentFilter.toList())
        assertEquals("1 month", fragment.searchAfter)
        assertEquals(1, fragment.durationOrder)
        assertEquals(3600L, fragment.minimumDuration)
        assertTrue(fragment.downloadedOnly)
        store.save(youtube, RememberedSearchFilters.State("playlists"))
        fragment.contentFilter = arrayOf("channels")
        session.restore(fragment, youtube, false)
        assertEquals(listOf("channels"), fragment.contentFilter.toList())
    }

    @Test
    fun restoredScreenSavedFeedAndExplicitSelectionsKeepTheirOwnChoices() {
        store.save(youtube, RememberedSearchFilters.State("videos"))
        val restored = SearchFragment.getInstance(youtube.serviceId, "")
        SearchFilterMemorySession(context, restored).restore(restored, youtube, true)
        assertTrue(restored.contentFilter.isEmpty())
        val saved = SearchFragment.getInstance(youtube.serviceId, "")
        saved.savedSearchFeedId = 42
        SearchFilterMemorySession(context, saved).restore(saved, youtube, false)
        assertTrue(saved.contentFilter.isEmpty())
        val explicit = SearchFragment.getInstance(youtube.serviceId, "")
        explicit.contentFilter = arrayOf("playlists")
        SearchFilterMemorySession(context, explicit).restore(explicit, youtube, false)
        assertEquals(listOf("playlists"), explicit.contentFilter.toList())
    }

    @Test
    fun actualApplyBindingSavesChangesAndApplyingDefaultFiltersClearsThem() {
        val fragment = SearchFragment.getInstance(youtube.serviceId, "")
        val session = SearchFilterMemorySession(context, fragment)
        set(fragment, "service", youtube)
        set(fragment, "searchFilterMemory", session)
        val apply = SearchFragment::class.java.getDeclaredMethod("applySearchFilters", String::class.java, List::class.java).apply { isAccessible = true }
        apply.invoke(fragment, "videos", emptyList<Int>())
        assertEquals("videos", store.read(youtube)!!.content)
        RememberedSearchFilters.clearRemembered(context, profile)
        // Applying an unchanged selection must still remember it after opting in or clearing.
        apply.invoke(fragment, "videos", emptyList<Int>())
        assertEquals("videos", store.read(youtube)!!.content)
        apply.invoke(fragment, "all", emptyList<Int>())
        assertNull(store.read(youtube))
    }

    @Test
    fun musicChoicesAndProfileOwnershipSurviveIndependentNewScreens() {
        store.save(youtube, RememberedSearchFilters.State("videos"))
        val regular = SearchFragment.getInstance(youtube.serviceId, "")
        val regularSession = SearchFilterMemorySession(context, regular)
        ServiceHelper.setYoutubeMusicMode(context)
        RememberedSearchFilters(context, profile, youtube.serviceId, true).save(youtube, RememberedSearchFilters.State("music_playlists"))
        val music = SearchFragment.getInstance(youtube.serviceId, "")
        music.contentFilter = arrayOf("music_songs")
        SearchFilterMemorySession(context, music).restore(music, youtube, false)
        assertEquals(listOf("music_playlists"), music.contentFilter.toList())
        assertFalse(music.downloadedOnly)
        val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
        ProfileManager.setActiveProfile(context, other.id)
        regular.contentFilter = arrayOf("music_videos")
        SearchFilterMemorySession.remember(regularSession, regular, youtube)
        assertFalse(RememberedSearchFilters.hasRemembered(context, other.id))
        val recreated = SearchFragment.getInstance(youtube.serviceId, "")
        recreated.searchFilterProfileId = profile
        SearchFilterMemorySession(context, recreated).restore(recreated, youtube, false)
        assertTrue(recreated.contentFilter.isEmpty())
        ProfileManager.setActiveProfile(context, profile)
        assertEquals("music_playlists", RememberedSearchFilters(context, profile, youtube.serviceId, true).read(youtube)!!.content)
    }

    @Test
    fun privateScreenDoesNotPersistFiltersAfterExit() {
        store.save(youtube, RememberedSearchFilters.State("videos"))
        IncognitoMode.setEnabled(context, true)
        try {
            val fragment = SearchFragment.getInstance(youtube.serviceId, "private")
            val session = SearchFilterMemorySession(context, fragment)
            session.restore(fragment, youtube, false)
            assertTrue(fragment.contentFilter.isEmpty())
            IncognitoMode.setEnabled(context, false)
            fragment.contentFilter = arrayOf("channels")
            SearchFilterMemorySession.remember(session, fragment, youtube)
            assertEquals("videos", store.read(youtube)!!.content)
        } finally {
            IncognitoMode.setEnabled(context, false)
        }
    }

    @Test
    fun publicScreenTicketRetiresAndPrivateMarkerStoresOnlyService() {
        val privacy = SearchScreenPrivacy(context)
        assertTrue(privacy.canPersist())
        try {
            IncognitoMode.setEnabled(context, true)
            IncognitoMode.setEnabled(context, false)
            assertFalse(privacy.canPersist())
            val state = Bundle()
            SearchScreenPrivacy.writeMarker(state, youtube.serviceId)
            assertEquals(youtube.serviceId, SearchScreenPrivacy.restoredService(state))
            assertEquals(1, state.size())
            assertTrue(SearchScreenPrivacy(context).canPersist())
        } finally {
            IncognitoMode.setEnabled(context, false)
        }
    }

    private fun set(fragment: SearchFragment, name: String, value: Any) {
        SearchFragment::class.java.getDeclaredField(name).apply { isAccessible = true }.set(fragment, value)
    }
}
