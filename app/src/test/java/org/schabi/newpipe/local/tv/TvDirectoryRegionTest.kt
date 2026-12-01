package org.schabi.newpipe.local.tv

import android.app.Application
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TvDirectoryRegionTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun region(code: String) = TvDirectorySelection(TvDirectorySource.IPTV_ORG, tvDirectoryRegions.single { it.code == code })

    private fun playlist(selection: TvDirectorySelection, url: String, id: String = "News.us@HD"): TvPlaylist = TvDirectory.prepare(
        selection,
        M3uParser.parse("#EXTM3U\n#EXTINF:-1 tvg-id=\"$id\" group-title=\"News\",News (720p)\n$url"),
        123L
    ).first

    @Test
    fun catalogsKeepCountriesRegionsWorldwideAndInternationalDistinct() {
        val regions = TvDirectory.choices(context, TvDirectorySource.IPTV_ORG, TvDirectoryScope.REGION)
        assertEquals(42, regions.size)
        assertEquals(42, regions.map { it.code }.toSet().size)
        assertTrue(regions.all { it.label(context).isNotBlank() })
        assertTrue(TvDirectory.choices(context, TvDirectorySource.FREE_TV, TvDirectoryScope.REGION).isEmpty())
        assertTrue(TvDirectory.choices(context, TvDirectorySource.FREE_TV, TvDirectoryScope.INTERNATIONAL).isEmpty())
        assertEquals("https://iptv-org.github.io/iptv/regions/latam.m3u", region("LATAM").address)
        assertEquals("https://iptv-org.github.io/iptv/regions/ww.m3u", region("WW").address)
        assertEquals("directory:iptv-org:region:EU", region("EU").id)
        val international = TvDirectorySelection(TvDirectorySource.IPTV_ORG, TvDirectoryInternational)
        assertEquals("https://iptv-org.github.io/iptv/countries/int.m3u", international.address)
        assertEquals("", international.country)
        assertThrows(IllegalArgumentException::class.java) { TvDirectorySelection(TvDirectorySource.FREE_TV, region("WW").area) }
        listOf(region("WW"), region("LATAM"), region("EU"), international).forEach { selection ->
            val restored = TvDirectory.selection(context, selection.id, selection.address)!!
            assertEquals(selection.id, restored.id)
            assertEquals(selection.area, restored.area)
            assertEquals("", restored.country)
        }
    }

    @Test
    fun legacyCountryIdsStillRefreshAndUnknownOrMismatchedDirectoriesAreRejected() {
        val selection = TvDirectory.selection(context, "directory:iptv-org:LB", "https://iptv-org.github.io/iptv/countries/lb.m3u")!!
        assertEquals(TvDirectoryScope.COUNTRY, selection.area.scope)
        assertEquals("LB", selection.country)
        assertEquals("directory:iptv-org:LB", selection.id)
        assertNull(TvDirectory.selection(context, "directory:iptv-org:WW", region("WW").address))
        assertNull(TvDirectory.selection(context, "directory:free-tv:region:WW", region("WW").address))
        assertNull(TvDirectory.selection(context, "directory:iptv-org:region:UNKNOWN", "https://iptv-org.github.io/iptv/regions/unknown.m3u"))
        assertNull(TvDirectory.selection(context, region("WW").id, "https://iptv-org.github.io/iptv/index.m3u"))
        val old = TvChannel("News", "https://old.example/live", tvgId = "news.us", country = "LB")
        val legacyJson = old.json().apply { remove("directoryScope") }
        val restored = TvChannel.parse(legacyJson)!!
        val replacement = playlist(selection, "https://new.example/live")
        val library = TvLibrary(listOf(replacement.copy(channels = listOf(restored))), setOf(restored.url))
        assertEquals(setOf("https://new.example/live"), library.withPlaylist(replacement).favorites)
        assertTrue(TvDirectory.stale(replacement, 123L + TvDirectory.REFRESH_INTERVAL))
    }

    @Test
    fun overlappingRegionsDeduplicateIdentifiedChannelsAndKeepFeedVariantsAndProvenance() {
        val us = TvDirectorySelection(TvDirectorySource.IPTV_ORG, TvDirectoryCountry("US", "United States", true, ""))
        val national = playlist(us, "https://country.example/live", "News.us@SD")
        val regional = playlist(region("LATAM"), "https://region.example/live", "News.us@HD")
        val distinctFeed = playlist(region("WW"), "https://feed.example/live", "News.us@LatinAmerica")
        val custom = national.channels.single().copy(country = "", directoryScope = "", url = "https://custom.example/live", origins = emptyList())
        val merged = combineTvChannels(national.channels + regional.channels + distinctFeed.channels + custom)
        assertEquals(3, merged.size)
        val news = merged.first()
        assertEquals(listOf("https://country.example/live", "https://region.example/live"), news.urls)
        val descriptor = TvPlaybackQueue.create(merged, news, news.urls[1], "profile-a")!!.item!!.directStreamDescriptor!!
        assertEquals(DirectStreamDescriptor.Source.IPTV_ORG, descriptor.source)
        assertEquals(regional.address, descriptor.sourceUrl)
        assertEquals("News.us@HD", descriptor.channelId)
        assertEquals("", descriptor.country)
        assertEquals("news.us@latinamerica", merged[1].tvgId)
        assertEquals(custom.url, merged[2].url)
    }

    @Test
    fun regionalIdentityAndFavoritesSurvivePersistenceAndRotatingUrlsWithoutPretendingToBeACountry() {
        val store = TvPlaylistStore(context, UUID.randomUUID().toString())
        try {
            val old = playlist(region("LATAM"), "https://old.example/live")
            store.write(TvLibrary(listOf(old), setOf(old.channels.single().url)))
            val restored = store.read()
            val channel = restored.playlists.single().channels.single()
            assertEquals("", channel.country)
            assertEquals("region:LATAM", channel.directoryScope)
            assertEquals(old.channels.single().directoryIdentity(), channel.directoryIdentity())
            val refresh = playlist(region("LATAM"), "https://replacement.example/live")
            store.write(restored.withPlaylist(refresh))
            assertEquals(setOf("https://replacement.example/live"), store.read().favorites)
        } finally {
            store.delete()
        }
    }

    @Test
    fun worldwideAndInternationalNamesDoNotJoinStationsWhenEitherIdIsMissing() {
        val imported = M3uParser.parse(
            """
            #EXTM3U
            #EXTINF:-1,News
            https://first.example/live
            #EXTINF:-1,News
            https://second.example/live
            #EXTINF:-1 tvg-id="News.us@HD",News
            https://identified.example/live
            """.trimIndent()
        )
        for (selection in listOf(region("WW"), TvDirectorySelection(TvDirectorySource.IPTV_ORG, TvDirectoryInternational))) {
            for (channels in listOf(imported.channels, imported.channels.reversed())) {
                val prepared = TvDirectory.prepare(selection, TvImport(channels, 0)).first.channels
                assertEquals(3, prepared.size)
                assertTrue(prepared.all { it.alternatives.isEmpty() })
                prepared.filter { it.tvgId.isEmpty() }.forEach { channel ->
                    assertEquals(channel.url, channel.directoryIdentity())
                }
            }
        }
    }

    @Test
    fun overlappingRegionsStillDeduplicateExactUrlsAndMatchingChannelIds() {
        val worldwide = playlist(region("WW"), "https://shared.example/live", "")
        val latinAmerica = playlist(region("LATAM"), "https://shared.example/live", "")
        val identified = playlist(region("WW"), "https://identified.example/one", "News.us@SD")
        val international = playlist(TvDirectorySelection(TvDirectorySource.IPTV_ORG, TvDirectoryInternational), "https://identified.example/two", "News.us@HD")
        val channels = combineTvChannels(worldwide.channels + latinAmerica.channels + identified.channels + international.channels)
        assertEquals(2, channels.size)
        assertEquals(listOf("https://shared.example/live"), channels.first().urls)
        assertEquals(listOf("https://identified.example/one", "https://identified.example/two"), channels.last().urls)
        assertEquals(listOf("News.us@SD", "News.us@HD"), channels.last().origins.map { it.channelId })
    }

    @Test
    fun unidentifiedBroadAreaFavoritesStayWithTheUrlWhileLegacyCountryNamesStillMatch() {
        for (selection in listOf(region("WW"), TvDirectorySelection(TvDirectorySource.IPTV_ORG, TvDirectoryInternational))) {
            val old = playlist(selection, "https://without-id.example/old", "")
            val replacement = playlist(selection, "https://without-id.example/unrelated", "")
            val library = TvLibrary(listOf(old), setOf(old.channels.single().url))
            assertEquals(emptySet<String>(), library.withPlaylist(replacement).favorites)
            assertEquals(library.favorites, library.withPlaylist(old.copy(updatedAt = 456L)).favorites)
        }

        val country = TvDirectorySelection(TvDirectorySource.IPTV_ORG, TvDirectoryCountry("LB", "Lebanon", true, "lebanon"))
        val old = playlist(country, "https://country.example/old", "")
        val legacy = old.copy(channels = old.channels.map { it.copy(directoryScope = "") })
        val replacement = playlist(country, "https://country.example/new", "")
        val library = TvLibrary(listOf(legacy), setOf(legacy.channels.single().url))
        assertEquals(setOf("https://country.example/new"), library.withPlaylist(replacement).favorites)
        val identified = playlist(country, "https://country.example/identified", "News.lb@HD")
        assertEquals(1, combineTvChannels(legacy.channels + identified.channels).size)
        assertEquals(1, combineTvChannels(identified.channels + legacy.channels).size)
    }

    @Test
    fun worldwideSizedFixtureKeepsAllChannelsThroughParsingStorageFilteringAndPlayback() {
        val count = 12000
        val source = buildString {
            append("#EXTM3U\n")
            repeat(count) { index ->
                append("#EXTINF:-1 tvg-id=\"Channel$index.us@HD\" tvg-logo=\"https://logos.example/$index.png\" group-title=\"News\",Channel $index (720p)\n")
                append("https://world.example/channels/$index/playlist.m3u8\n")
            }
        }
        val imported = M3uParser.parse(TvPlaylistLoader.read(source.byteInputStream(), TvPlaylistLimits.DIRECTORY), limits = TvPlaylistLimits.DIRECTORY)
        val worldwide = TvDirectory.prepare(region("WW"), imported, 123L).first
        val store = TvPlaylistStore(context, UUID.randomUUID().toString())
        val otherProfile = TvPlaylistStore(context, UUID.randomUUID().toString())
        try {
            val favorite = worldwide.channels.last().url
            store.write(TvLibrary(listOf(worldwide), setOf(favorite)))
            val restored = store.read()
            val visible = combineTvChannels(restored.playlists.flatMap { it.channelsWithOrigins() })
            assertEquals(count, visible.size)
            assertEquals(count, restored.playlists.single().streamCount)
            assertEquals("Channel 11999", visible.last().name)
            val favorites = visible.filter { it.urls.any(restored.favorites::contains) }
            assertEquals(1, favorites.size)
            assertEquals(favorite, favorites.single().url)
            val queue = TvPlaybackQueue.create(favorites, favorites.single(), favorite, "world-profile")!!
            assertEquals("Channel11999.us@HD", queue.item!!.directStreamDescriptor!!.channelId)
            assertEquals(worldwide.address, queue.item!!.directStreamDescriptor!!.sourceUrl)
            assertEquals(region("WW").id, TvDirectory.selection(context, restored.playlists.single())!!.id)
            assertTrue(otherProfile.read().playlists.isEmpty())
            otherProfile.write(TvLibrary(listOf(playlist(region("LATAM"), "https://other.example/live"))))
            store.delete()
            assertEquals(1, otherProfile.read().playlists.single().channels.size)
        } finally {
            store.delete()
            otherProfile.delete()
        }
    }

    @Test
    fun directoryAndAggregateLimitsFailAtomicallyAndCannotBeClaimedByCustomPlaylists() {
        val store = TvPlaylistStore(context, UUID.randomUUID().toString())
        val saved = TvLibrary(listOf(playlist(region("WW"), "https://saved.example/live")))
        try {
            store.write(saved)
            val sample = saved.playlists.single().channels.single()
            val tooManyForCustom = List(TvPlaylistLimits.IMPORT.maxStreams + 1) { sample.copy(url = "https://many.example/$it") }
            val base = saved.playlists.single().copy(channels = tooManyForCustom)
            listOf(base.copy(id = "custom"), base.copy(address = "https://untrusted.example/list.m3u")).forEach { oversized ->
                assertThrows(TvPlaylistLimitException::class.java) { store.write(TvLibrary(listOf(oversized))) }
                assertEquals(saved, store.read())
            }
            val tooManyForDirectory = List(TvPlaylistLimits.DIRECTORY.maxStreams + 1) { sample }
            assertThrows(TvPlaylistLimitException::class.java) { store.write(TvLibrary(listOf(base.copy(channels = tooManyForDirectory)))) }
            val first = base.copy(channels = List(15000) { sample })
            val second = playlist(region("EUR"), "https://europe.example/live").copy(channels = List(15001) { sample })
            assertThrows(TvPlaylistLimitException::class.java) { store.write(TvLibrary(listOf(first, second))) }
            val oversizedBytes = base.copy(channels = listOf(sample.copy(group = "x".repeat(TvPlaylistStore.MAX_LIBRARY_BYTES))))
            assertThrows(TvPlaylistLimitException::class.java) { store.write(TvLibrary(listOf(oversizedBytes))) }
            assertEquals(saved, store.read())
            assertFalse(store.read().playlists.isEmpty())
        } finally {
            store.delete()
        }
    }
}
