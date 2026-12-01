/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.search

import android.app.Application
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandlerFactory
import org.schabi.newpipe.extractor.search.filter.Filter
import org.schabi.newpipe.extractor.search.filter.FilterGroup
import org.schabi.newpipe.extractor.search.filter.FilterItem
import org.schabi.newpipe.extractor.services.youtube.YoutubeService
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RememberedSearchFiltersTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val profile = ProfileManager.DEFAULT_PROFILE_ID

    @Before
    fun setUp() {
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
    }

    @Test
    fun optInIsRequiredAndIncognitoDoesNotReplaceRememberedChoices() {
        val service = service()
        val store = store()
        val choice = RememberedSearchFilters.State("videos", listOf(12, 22, 32, 41), "2 weeks", "", 1, 3600, 7200, true)
        store.save(service, choice)
        assertNull(store.read(service))
        assertFalse(RememberedSearchFilters.hasRemembered(context, profile))
        RememberedSearchFilters.setEnabled(context, profile, true)
        store.save(service, choice)
        assertEquals(choice, store.read(service))
        IncognitoMode.setEnabled(context, true)
        store.save(service, choice.copy(content = "playlists"))
        assertEquals(choice, store.read(service))
        RememberedSearchFilters.setEnabled(context, profile, false)
        assertNull(store.read(service))
    }

    @Test
    fun stableGroupAndItemNamesSurviveRenumberingAndDropRetiredChoices() {
        RememberedSearchFilters.setEnabled(context, profile, true)
        store().save(service(), RememberedSearchFilters.State("videos", listOf(12, 22, 31, 41)))
        val updated = store().read(service(shift = 1000))!!
        assertEquals(listOf(1012, 1022, 1031, 1041), updated.sortFilters)
        val retired = store().read(service(shift = 2000, retireWeek = true))!!
        assertEquals(listOf(2012, 2021, 2031, 2041), retired.sortFilters)
        assertEquals("videos", retired.content)
    }

    @Test
    fun contentVariantsRemoveUnsupportedSortChoicesAndApplyingDefaultsClearsMemory() {
        RememberedSearchFilters.setEnabled(context, profile, true)
        val service = service()
        store().save(service, RememberedSearchFilters.State("playlists", listOf(12, 22, 32, 41)))
        assertEquals(listOf(12), store().read(service)!!.sortFilters)
        store().save(service, RememberedSearchFilters.State("all", listOf(11, 21, 31)))
        assertNull(store().read(service))
        assertFalse(RememberedSearchFilters.hasRemembered(context, profile))
    }

    @Test
    fun serviceMusicAndProfileChoicesAreIndependentAndStaleOwnersCannotWrite() {
        val youtube = service()
        val otherService = service(id = 1)
        RememberedSearchFilters.setEnabled(context, profile, true)
        store().save(youtube, RememberedSearchFilters.State("videos"))
        store(serviceId = 0, music = true).save(youtube, RememberedSearchFilters.State("music_videos"))
        store(serviceId = 1).save(otherService, RememberedSearchFilters.State("playlists"))
        assertEquals("videos", store().read(youtube)!!.content)
        assertEquals("music_videos", store(music = true).read(youtube)!!.content)
        assertEquals("playlists", store(serviceId = 1).read(otherService)!!.content)
        val oldOwner = store()
        val otherProfile = requireNotNull(ProfileManager.createProfile(context, "Other"))
        ProfileManager.setActiveProfile(context, otherProfile.id)
        assertNull(oldOwner.read(youtube))
        oldOwner.save(youtube, RememberedSearchFilters.State("playlists"))
        assertFalse(RememberedSearchFilters.isEnabled(context, otherProfile.id))
        RememberedSearchFilters.setEnabled(context, otherProfile.id, true)
        val otherStore = RememberedSearchFilters(context, otherProfile.id, 0, false)
        assertNull(otherStore.read(youtube))
        otherStore.save(youtube, RememberedSearchFilters.State("playlists"))
        assertEquals("playlists", otherStore.read(youtube)!!.content)
        ProfileManager.setActiveProfile(context, profile)
        assertEquals("videos", oldOwner.read(youtube)!!.content)
        RememberedSearchFilters.clearRemembered(context, profile)
        assertNull(oldOwner.read(youtube))
        assertNull(store(music = true).read(youtube))
        assertNull(store(serviceId = 1).read(otherService))
        assertTrue(RememberedSearchFilters.isEnabled(context, profile))
        ProfileManager.setActiveProfile(context, otherProfile.id)
        assertEquals("playlists", otherStore.read(youtube)!!.content)
        RememberedSearchFilters.clearProfile(context, otherProfile.id)
        assertFalse(RememberedSearchFilters.isEnabled(context, otherProfile.id))
        assertFalse(RememberedSearchFilters.hasRemembered(context, otherProfile.id))
    }

    @Test
    fun invalidBackupsCannotRestoreUnknownContentDatesOrDurationRanges() {
        RememberedSearchFilters.setEnabled(context, profile, true)
        val service = service()
        store().save(service, RememberedSearchFilters.State("videos", after = "bad date", order = 12, minimum = -1, maximum = -2))
        val restored = store().read(service)!!
        assertEquals("", restored.after)
        assertEquals(0, restored.order)
        assertEquals(0L, restored.minimum)
        assertEquals(0L, restored.maximum)
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val key = prefs.all.keys.single { it.startsWith("remembered_search_filters_") }
        prefs.edit().putString(key, "{\"version\":1,\"content\":\"removed_content\"}").commit()
        assertNull(store().read(service))
        prefs.edit().putString(key, "not json").commit()
        assertNull(store().read(service))
        prefs.edit().putInt(key, 5).commit()
        assertNull(store().read(service))
    }

    private fun store(serviceId: Int = 0, music: Boolean = false) = RememberedSearchFilters(context, profile, serviceId, music)

    private fun service(id: Int = 0, shift: Int = 0, retireWeek: Boolean = false): StreamingService {
        fun item(number: Int, name: String) = FilterItem(shift + number, name)
        fun group(name: String, exclusive: Boolean, vararg items: FilterItem) = FilterGroup(0, name, exclusive, arrayOf(*items))
        val content = Filter.Builder(arrayOf(group("content", true, item(1, "all"), item(2, "videos"), item(3, "playlists"), item(4, "music_songs"), item(5, "music_videos")))).build()
        val sort = group("sortby", true, item(11, "relevance"), item(12, "date"))
        val uploaded = group("upload_date", true, *if (retireWeek) arrayOf(item(21, "all")) else arrayOf(item(21, "all"), item(22, "past_week")))
        val duration = group("duration", true, item(31, "all"), item(32, "long_video"))
        val features = group("features", false, item(41, "HD"))
        val videoSort = Filter.Builder(arrayOf(sort, uploaded, duration, features)).build()
        val playlistSort = Filter.Builder(arrayOf(sort)).build()
        val factory = mock(SearchQueryHandlerFactory::class.java)
        `when`(factory.availableContentFilter).thenReturn(content)
        `when`(factory.availableSortFilter).thenReturn(videoSort)
        `when`(factory.getContentFilterSortFilterVariant(anyInt())).thenAnswer { invocation ->
            when (invocation.getArgument<Int>(0) - shift) {
                3 -> playlistSort
                4, 5 -> null
                else -> videoSort
            }
        }
        // Construct the service so its public final serviceId field has the real identity.
        return object : YoutubeService(id) {
            override fun getSearchQHFactory() = factory
        }
    }
}
