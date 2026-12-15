/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Application
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ScreenshotFrameTest {
    private val player = mock(Player::class.java)
    private val tracks = mock(Tracks::class.java)
    private val item = MediaItem.fromUri("https://example.org/video")
    private var enabled = false
    private val frame: ScreenshotFrame = ScreenshotFrame(::refresh)

    private fun refresh() {
        enabled = frame.ready(player, checkNotNull(player.currentMediaItem))
    }

    private fun state(value: Int) {
        `when`(player.playbackState).thenReturn(value)
        frame.onPlaybackStateChanged(value)
    }

    @Test
    fun firstFrameBeforeReadyRecoversAfterBufferingAndTrackSelection() {
        `when`(player.currentMediaItem).thenReturn(item)
        `when`(player.currentTracks).thenReturn(tracks)
        `when`(player.playbackState).thenReturn(Player.STATE_BUFFERING)
        frame.rendered(player)
        verify(player).addListener(frame)
        assertFalse(enabled)
        state(Player.STATE_READY)
        assertFalse(enabled)
        `when`(tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)).thenReturn(true)
        frame.onTracksChanged(tracks)
        assertTrue(enabled)
        state(Player.STATE_BUFFERING)
        assertFalse(enabled)
        state(Player.STATE_READY)
        assertTrue(enabled)
        `when`(tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)).thenReturn(false)
        frame.onTracksChanged(tracks)
        assertFalse(enabled)
    }

    @Test
    fun replacementAndRetirementRequireAnotherRenderedFrame() {
        `when`(player.currentMediaItem).thenReturn(item)
        `when`(player.currentTracks).thenReturn(tracks)
        `when`(tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)).thenReturn(true)
        state(Player.STATE_READY)
        assertFalse(enabled)
        frame.rendered(player)
        assertTrue(enabled)
        val replacement = MediaItem.fromUri("https://example.org/next")
        `when`(player.currentMediaItem).thenReturn(replacement)
        state(Player.STATE_READY)
        assertFalse(enabled)
        frame.rendered(player)
        assertTrue(enabled)
        verify(player).addListener(frame)
        frame.clear()
        verify(player).removeListener(frame)
        assertFalse(frame.ready(player, replacement))
    }
}
