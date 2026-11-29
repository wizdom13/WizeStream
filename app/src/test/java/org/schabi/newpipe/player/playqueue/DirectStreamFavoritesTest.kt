/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import android.app.Application
import androidx.preference.PreferenceManager
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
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
import org.schabi.newpipe.local.radio.RadioStation
import org.schabi.newpipe.local.radio.RadioStationStore
import org.schabi.newpipe.local.tv.M3uParser
import org.schabi.newpipe.local.tv.TvDirectory
import org.schabi.newpipe.local.tv.TvDirectoryCountry
import org.schabi.newpipe.local.tv.TvDirectorySelection
import org.schabi.newpipe.local.tv.TvDirectorySource
import org.schabi.newpipe.local.tv.TvLibrary
import org.schabi.newpipe.local.tv.TvPlaybackQueue
import org.schabi.newpipe.local.tv.TvPlaylist
import org.schabi.newpipe.local.tv.TvPlaylistStore
import org.schabi.newpipe.local.tv.channelsWithOrigins
import org.schabi.newpipe.local.tv.withPlaylist
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DirectStreamFavoritesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var profile: String
    private val createdProfiles = mutableListOf<String>()

    @Before
    fun setUp() {
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        profile = ProfileManager.getActiveProfileId(context)
        createdProfiles.add(profile)
        TvPlaylistStore(context, profile).delete()
        RadioStationStore(context, profile).delete()
    }

    @After
    fun tearDown() {
        createdProfiles.forEach {
            TvPlaylistStore(context, it).delete()
            RadioStationStore(context, it).delete()
        }
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
    }

    @Test
    fun radioDetailFavoritesPreserveMetadataAndOtherSavedStations() = runBlocking {
        val first = RadioStation("First", "https://radio.example/first", stationId = "first-id", country = "Lebanon", source = DirectStreamDescriptor.Source.RADIO_BROWSER)
        val second = RadioStation("Second", "https://radio.example/second", source = DirectStreamDescriptor.Source.CUSTOM)
        val item = first.queueItem(profile)
        assertEquals(false, DirectStreamFavorites.isFavorite(context, item))
        assertTrue(DirectStreamFavorites.setFavorite(context, item, true))
        assertTrue(RadioStationStore(context, profile).setFavorite(second, true))
        assertEquals(true, DirectStreamFavorites.isFavorite(context, item))
        assertEquals(first, RadioStationStore(context, profile).read().first { it.url == first.url })
        assertTrue(DirectStreamFavorites.setFavorite(context, item, false))
        assertEquals(listOf(second), RadioStationStore(context, profile).read())
    }

    @Test
    fun staleProfileActionsCannotModifyEitherProfilesFavorites() = runBlocking {
        val item = RadioStation("Station", "https://radio.example/live").queueItem(profile)
        val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
        createdProfiles.add(other.id)
        assertTrue(ProfileManager.setActiveProfile(context, other.id))

        assertNull(DirectStreamFavorites.isFavorite(context, item))
        assertFalse(DirectStreamFavorites.setFavorite(context, item, true))
        assertTrue(RadioStationStore(context, profile).read().isEmpty())
        assertTrue(RadioStationStore(context, other.id).read().isEmpty())
        val legacy = PlayQueueItem.radioStation("Legacy", item.url, null, false, null)
        assertNull(DirectStreamFavorites.isFavorite(context, legacy))
        assertFalse(DirectStreamFavorites.setFavorite(context, legacy, true))
    }

    @Test
    fun tvFavoritesUseCurrentStorageAndPreserveConcurrentChannelAndPlaylistChanges() = runBlocking {
        val first = playlist("first", "First", "https://tv.example/first")
        val second = playlist("second", "Second", "https://tv.example/second")
        val store = TvPlaylistStore(context, profile)
        store.write(TvLibrary(listOf(first, second)))
        val items = listOf(first, second).map { source ->
            val channels = source.channelsWithOrigins()
            TvPlaybackQueue.create(channels, channels.single(), channels.single().url, profile)!!.item!!
        }
        val third = playlist("third", "Third", "https://tv.example/third")
        store.update { it.withPlaylist(third) }
        val results = items.map { item -> async { DirectStreamFavorites.setFavorite(context, item, true) } }.awaitAll()
        assertTrue(results.all { it })
        assertEquals(setOf(items[0].url, items[1].url), store.read().favorites)
        assertEquals(3, store.read().playlists.size)
        assertTrue(DirectStreamFavorites.setFavorite(context, items[0], false))
        assertEquals(setOf(items[1].url), store.read().favorites)
    }

    @Test
    fun anOfficialChannelCanBeFavoritedAfterItsDirectoryRotatesTheStreamUrl() = runBlocking {
        val selection = TvDirectorySelection(TvDirectorySource.IPTV_ORG, TvDirectoryCountry("LB", "Lebanon", true, "lebanon"))
        fun directory(url: String): TvPlaylist = TvDirectory.prepare(
            selection,
            M3uParser.parse("#EXTM3U\n#EXTINF:-1 tvg-id=\"News.lb@HD\",News\n$url")
        ).first
        val old = directory("https://old.example/live")
        val channels = old.channelsWithOrigins()
        val item = TvPlaybackQueue.create(channels, channels.single(), channels.single().url, profile)!!.item!!
        val fresh = directory("https://new.example/live")
        val store = TvPlaylistStore(context, profile)
        store.write(TvLibrary(listOf(fresh)))
        assertTrue(DirectStreamFavorites.setFavorite(context, item, true))
        assertEquals(setOf("https://new.example/live"), store.read().favorites)
        assertEquals(true, DirectStreamFavorites.isFavorite(context, item))
        store.write(TvLibrary())
        assertNull(DirectStreamFavorites.isFavorite(context, item))
        assertFalse(DirectStreamFavorites.setFavorite(context, item, true))
    }

    private fun playlist(id: String, name: String, url: String): TvPlaylist = TvPlaylist(
        id,
        name,
        "https://tv.example/$id.m3u",
        M3uParser.parse("#EXTM3U\n#EXTINF:-1,$name\n$url").channels
    )
}
