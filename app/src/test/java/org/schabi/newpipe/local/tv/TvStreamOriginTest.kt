/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tv

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TvStreamOriginTest {
    private val country = TvDirectoryCountry("LB", "Lebanon", true, "lebanon")

    @Test
    fun mergedAlternativesKeepTheirOwnDirectoryAndExactOriginalIdsThroughStorage() {
        fun playlist(source: TvDirectorySource, id: String, url: String): TvPlaylist = TvDirectory.prepare(
            TvDirectorySelection(source, country),
            M3uParser.parse("#EXTM3U\n#EXTINF:-1 tvg-id=\"$id\" group-title=\"News\",News (720p)\n$url"),
            123L
        ).first
        val iptv = playlist(TvDirectorySource.IPTV_ORG, "News.lb@SD", "https://iptv.example/live.m3u8")
        val free = playlist(TvDirectorySource.FREE_TV, "News.lb@HD", "https://free.example/live.m3u8")
        val store = TvPlaylistStore(RuntimeEnvironment.getApplication(), "origin-test")
        try {
            store.write(TvLibrary(listOf(iptv, free)))
            val restored = store.read()
            val visible = combineTvChannels(restored.playlists.flatMap { it.channelsWithOrigins() })
            val channel = visible.single()
            assertEquals("news.lb", channel.tvgId)
            assertEquals(2, channel.urls.size)
            val primary = TvPlaybackQueue.create(visible, channel, channel.urls[0], "profile-a")!!.item!!.directStreamDescriptor!!
            val alternative = TvPlaybackQueue.create(visible, channel, channel.urls[1], "profile-a")!!.item!!.directStreamDescriptor!!
            assertEquals(DirectStreamDescriptor.Source.IPTV_ORG, primary.source)
            assertEquals("News.lb@SD", primary.channelId)
            assertEquals(iptv.address, primary.sourceUrl)
            assertEquals(DirectStreamDescriptor.Source.FREE_TV, alternative.source)
            assertEquals("News.lb@HD", alternative.channelId)
            assertEquals(free.address, alternative.sourceUrl)
            assertEquals(channel.urls, alternative.favoriteUrls)
            assertEquals("profile-a", alternative.profileId)
            assertNull(TvPlaybackQueue.create(visible, channel, "https://unrelated.example/live", "profile-a"))
        } finally {
            store.delete()
        }
    }

    @Test
    fun anImportedTvgIdDoesNotClaimIptvOrgProvenance() {
        val channels = M3uParser.parse("#EXTM3U\n#EXTINF:-1 tvg-id=\"SomeChannel.US@HD\",Custom\nhttps://custom.example/live").channels
        val playlist = TvPlaylist("custom", "My playlist", "https://custom.example/list.m3u", channels)
        val visible = playlist.channelsWithOrigins()
        val item = TvPlaybackQueue.create(visible, visible.single(), visible.single().url, "profile-a")!!.item!!
        assertEquals(DirectStreamDescriptor.Source.PLAYLIST, item.directStreamDescriptor!!.source)
        assertEquals("My playlist", item.directStreamDescriptor!!.sourceName)
        assertEquals("SomeChannel.US@HD", item.directStreamDescriptor!!.channelId)
    }

    @Test
    fun legacyDirectoryCachesDoNotFabricateLostOriginalIds() {
        val channel = TvChannel("News", "https://tv.example/live", tvgId = "news.lb", country = "LB")
        val playlist = TvPlaylist("directory:iptv-org:LB", "IPTV-org · Lebanon", country.address(TvDirectorySource.IPTV_ORG), listOf(channel))
        val visible = playlist.channelsWithOrigins()
        val descriptor = TvPlaybackQueue.create(visible, visible.single(), channel.url, "profile-a")!!.item!!.directStreamDescriptor!!
        assertEquals("", descriptor.channelId)
        assertEquals(DirectStreamDescriptor.Source.PLAYLIST, descriptor.source)
        assertEquals(playlist.address, descriptor.sourceUrl)
    }
}
