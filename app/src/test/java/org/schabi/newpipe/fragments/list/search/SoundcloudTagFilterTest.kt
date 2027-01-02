/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.search

import android.app.Application
import androidx.preference.PreferenceManager
import com.grack.nanojson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.services.soundcloud.extractors.SoundcloudSearchTags
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SoundcloudTagFilterTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val profile = ProfileManager.DEFAULT_PROFILE_ID

    private fun create() = SoundcloudTagFilter(context, profile, SearchScreenPrivacy(context))

    @Test
    fun genresQuotedTagsAndPagesUseExactCaseInsensitiveMatches() {
        val tags = SoundcloudSearchTags.read(
            JsonObject().apply {
                put("genre", "Ambient")
                put("tag_list", """ambient "Deep House" #LoFi""")
            }
        )
        assertEquals(listOf("Ambient", "Deep House", "LoFi"), tags)
        assertTrue(SoundcloudSearchTags.read(JsonObject()).isEmpty())
        val first = StreamInfoItem(1, "a", "First", StreamType.AUDIO_STREAM).apply { searchTags = tags }
        val other = StreamInfoItem(1, "b", "Other", StreamType.AUDIO_STREAM)
        val later = StreamInfoItem(1, "c", "Later", StreamType.AUDIO_STREAM).apply { searchTags = listOf("Jazz") }
        val filter = create()
        filter.select(listOf("deep house", "jazz"))
        assertEquals(listOf(first), filter.filter(listOf(first, other)))
        assertEquals(listOf(first, later), filter.filter(listOf(first, other, later)))
        filter.select(emptyList())
        assertEquals(listOf(first, other), filter.filter(listOf(first, other)))
    }

    @Test
    fun defaultFollowsNewArtistsWithConsentAndOutsideIncognito() {
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        val filter = create()
        filter.search("Artist")
        filter.select(listOf("Jazz"))
        assertFalse(RememberedSearchFilters.hasRemembered(context, profile))
        RememberedSearchFilters.setEnabled(context, profile, true)
        filter.select(listOf("Jazz"))
        assertTrue(create().apply { search(" artist ") }.active)
        filter.search("Other")
        assertTrue(filter.active)
        assertTrue(create().apply { search("Third") }.active)
        IncognitoMode.setEnabled(context, true)
        assertFalse(create().apply { search("Artist") }.active)
        IncognitoMode.setEnabled(context, false)
        RememberedSearchFilters.clearRemembered(context, profile)
        assertFalse(create().apply { search("Artist") }.active)
    }

    @Test
    fun perArtistOverridesSurviveDefaultChangesAndCanBePromoted() {
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        RememberedSearchFilters.setEnabled(context, profile, true)
        val jazz = StreamInfoItem(1, "a", "Jazz", StreamType.AUDIO_STREAM).apply { searchTags = listOf("Jazz") }
        val rock = StreamInfoItem(1, "b", "Rock", StreamType.AUDIO_STREAM).apply { searchTags = listOf("Rock") }
        val tracks = listOf(jazz, rock)
        fun results(query: String) = create().apply { search(query) }.filter(tracks)
        val filter = create()
        filter.search("Artist")
        filter.select(listOf("Rock"), onlyThisQuery = true)
        filter.search("Another")
        filter.select(listOf("Jazz"))
        assertEquals(listOf(rock), results(" artist "))
        assertEquals(listOf(jazz), results("New"))
        filter.search("New")
        filter.select(emptyList(), onlyThisQuery = true)
        assertEquals(tracks, results("New"))
        assertEquals(listOf(jazz), results("Another"))
        filter.search("Artist")
        filter.select(listOf("Rock"), onlyThisQuery = false)
        assertEquals(listOf(rock), results("Another"))
        filter.search("Another")
        filter.select(emptyList())
        assertEquals(tracks, results("Artist"))
        assertEquals(tracks, results("Other"))
    }

    @Test
    fun incognitoAndDisabledSearchesCannotReplaceTheDefault() {
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        RememberedSearchFilters.setEnabled(context, profile, true)
        create().apply {
            search("Jazz artist")
            select(listOf("Jazz"))
        }
        IncognitoMode.setEnabled(context, true)
        val privateScreen = create()
        privateScreen.search("Other")
        assertFalse(privateScreen.active)
        IncognitoMode.setEnabled(context, false)
        privateScreen.select(emptyList())
        RememberedSearchFilters.setEnabled(context, profile, false)
        val disabled = create()
        disabled.search("New")
        assertFalse(disabled.active)
        disabled.select(emptyList())
        RememberedSearchFilters.setEnabled(context, profile, true)
        assertTrue(create().apply { search("Again") }.active)
        RememberedSearchFilters.clearProfile(context, profile)
        assertFalse(RememberedSearchFilters.hasRemembered(context, profile))
    }
}
