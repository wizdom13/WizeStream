/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class TvBulkFavoritesTest {
    @Test
    fun savesAndRemovesSelectedCurrentStreamsWithoutRevivingRemovedSources() {
        val first = TvChannel("First", "https://example.com/a", alternatives = listOf("https://example.com/b"))
        val second = TvChannel("Second", "https://example.com/c")
        val stale = TvChannel("Removed", "https://example.com/d")
        val library = TvLibrary(listOf(TvPlaylist("test", "Test", null, listOf(first, second))), setOf(second.url))
        val saved = library.withFavoriteChannels(listOf(first, stale), true)
        assertEquals(setOf(first.url, first.alternatives.single(), second.url), saved.favorites)
        assertEquals(setOf(second.url), saved.withFavoriteChannels(listOf(first), false).favorites)
        assertEquals(library.playlists, saved.playlists)
    }
}
