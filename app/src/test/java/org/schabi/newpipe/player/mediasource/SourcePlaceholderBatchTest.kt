/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasource

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SourcePlaceholderBatchTest {
    @Test
    fun expansionPreservesPositionsAndIsIdempotent() {
        val playlist = ManagedMediaSourcePlaylist()
        playlist.expand()
        val first = playlist.parentMediaSource.getMediaSource(0)
        SourcePlaceholderBatch.expandToSize(playlist, 10_000)
        assertEquals(10_000, playlist.size())
        assertSame(first, playlist.parentMediaSource.getMediaSource(0))
        // Media3 exposes a masking wrapper; inspect the logical managed source via its tag.
        assertSame(PlaceholderMediaSource.COPY, playlist.get(0))
        assertSame(PlaceholderMediaSource.COPY, playlist.get(9_999))
        SourcePlaceholderBatch.expandToSize(playlist, 10_000)
        SourcePlaceholderBatch.expandToSize(playlist, 5)
        assertEquals(10_000, playlist.size())
        SourcePlaceholderBatch.expandToSize(playlist, 10_001)
        assertEquals(10_001, playlist.size())
        assertSame(PlaceholderMediaSource.COPY, playlist.get(10_000))
        assertSame(first, playlist.parentMediaSource.getMediaSource(0))
    }

    @Test
    fun removalIgnoresIndicesOutsideThePlaylist() {
        val playlist = ManagedMediaSourcePlaylist()
        playlist.remove(0)
        playlist.remove(-1)
        assertEquals(0, playlist.size())

        SourcePlaceholderBatch.expandToSize(playlist, 2)
        val first = playlist.parentMediaSource.getMediaSource(0)
        playlist.remove(-1)
        playlist.remove(2)
        playlist.remove(Int.MAX_VALUE)
        assertEquals(2, playlist.size())
        assertSame(first, playlist.parentMediaSource.getMediaSource(0))

        playlist.remove(1)
        assertEquals(1, playlist.size())
        playlist.remove(0)
        assertEquals(0, playlist.size())
        playlist.remove(0)
        assertEquals(0, playlist.size())
    }
}
