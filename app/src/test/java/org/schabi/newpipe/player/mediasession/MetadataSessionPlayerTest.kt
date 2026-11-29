/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasession

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MetadataSessionPlayerTest {
    @Test
    fun resolvedSongPublishesMetadataEventsWithoutTouchingTimelinePositionOrPlayback() {
        val source = MutableSource()
        val transport = RecordingTransport(source)
        var resolved: MediaMetadata? = null
        MetadataSessionPlayer(transport) { resolved ?: it }.use { wrapper ->
            assertEquals("Station A", wrapper.mediaMetadata.title)
            val timeline = source.currentTimeline
            val item = source.currentMediaItem
            val metadataEvents = mutableListOf<MediaMetadata>()
            val eventFlags = mutableListOf<Int>()
            var discontinuities = 0
            var transitions = 0
            wrapper.addListener(object : Player.Listener {
                override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                    metadataEvents.add(mediaMetadata)
                }

                override fun onEvents(player: Player, events: Player.Events) {
                    assertSame(wrapper, player)
                    for (index in 0 until events.size()) eventFlags.add(events.get(index))
                }

                override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                    discontinuities++
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    transitions++
                }
            })
            resolved = MediaMetadata.Builder().setTitle("New song").setArtist("Artist")
                .setArtworkUri(Uri.parse("https://images.example/song.jpg")).build()
            wrapper.refreshMetadata()
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(listOf(resolved), metadataEvents)
            assertEquals(listOf(Player.EVENT_MEDIA_METADATA_CHANGED), eventFlags)
            assertEquals(0, discontinuities)
            assertEquals(0, transitions)
            assertSame(timeline, source.currentTimeline)
            assertSame(item, source.currentMediaItem)
            assertEquals(12_345L, wrapper.currentPosition)
            assertEquals(Player.STATE_READY, wrapper.playbackState)
            assertFalse(wrapper.playWhenReady)
            assertTrue(source.actions.isEmpty())
            assertTrue(transport.actions.isEmpty())

            wrapper.refreshMetadata()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, metadataEvents.size)
        }
        assertFalse(source.released)
        assertEquals(0, transport.listeners.size)
    }

    @Test
    fun underlyingMetadataChangesReachListenersAndClearingOverrideRestoresStationMetadata() {
        val source = MutableSource()
        var song: String? = "Song"
        MetadataSessionPlayer(source) { base -> song?.let { base.buildUpon().setTitle(it).build() } ?: base }.use { wrapper ->
            assertEquals("Song", wrapper.mediaMetadata.title)
            val titles = mutableListOf<CharSequence?>()
            wrapper.addListener(object : Player.Listener {
                override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                    titles.add(mediaMetadata.title)
                }
            })
            song = null
            source.updateMetadata(MediaMetadata.Builder().setTitle("Station B").build())
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf("Station B"), titles)
            assertEquals("Station B", wrapper.mediaMetadata.title)
        }
    }

    @Test
    fun transportCommandsKeepTheExistingPlayPauseAndQueueOverrides() {
        val source = MutableSource()
        val transport = RecordingTransport(source)
        MetadataSessionPlayer(transport) { it }.use { wrapper ->
            wrapper.play()
            wrapper.pause()
            wrapper.seekToNextMediaItem()
            wrapper.seekToPreviousMediaItem()
            wrapper.seekToNext()
            wrapper.seekToPrevious()
            wrapper.seekTo(1, 6_000)
            assertEquals(listOf("play", "pause", "next-item", "previous-item", "next", "previous", "seek:1:6000"), transport.actions)
            assertEquals(1, source.currentMediaItemIndex)
            assertEquals(6_000L, source.currentPosition)
        }
        assertFalse(source.released)
    }

    @Test
    fun closingRemovesOnlyOwnedListenersAndDoesNotReleaseOrStopPlayback() {
        val source = MutableSource()
        val transport = RecordingTransport(source)
        val existingListener = object : Player.Listener { }
        transport.addListener(existingListener)
        var resolutions = 0
        val wrapper = MetadataSessionPlayer(transport) {
            resolutions++
            it
        }
        assertEquals("Station A", wrapper.mediaMetadata.title)
        assertEquals(2, transport.listeners.size)
        wrapper.close()
        wrapper.close()
        val atClose = resolutions
        wrapper.refreshMetadata()
        source.updateMetadata(MediaMetadata.Builder().setTitle("Still playing").build())
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(atClose, resolutions)
        assertEquals(1, transport.listeners.size)
        assertTrue(transport.listeners.contains(existingListener))
        assertFalse(source.released)
        assertEquals(Player.STATE_READY, source.playbackState)
        assertTrue(transport.actions.isEmpty())
        assertTrue(source.actions.isEmpty())
        transport.removeListener(existingListener)
        source.release()
    }

    private class RecordingTransport(player: Player) : ForwardingPlayer(player) {
        val actions = mutableListOf<String>()
        val listeners = linkedSetOf<Player.Listener>()
        override fun addListener(listener: Player.Listener) {
            listeners.add(listener)
            super.addListener(listener)
        }
        override fun removeListener(listener: Player.Listener) {
            listeners.remove(listener)
            super.removeListener(listener)
        }
        override fun play() {
            actions.add("play")
            super.play()
        }
        override fun pause() {
            actions.add("pause")
            super.pause()
        }
        override fun seekToNextMediaItem() {
            actions.add("next-item")
            super.seekToNextMediaItem()
        }
        override fun seekToPreviousMediaItem() {
            actions.add("previous-item")
            super.seekToPreviousMediaItem()
        }
        override fun seekToNext() {
            actions.add("next")
            super.seekToNext()
        }
        override fun seekToPrevious() {
            actions.add("previous")
            super.seekToPrevious()
        }
        override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
            actions.add("seek:$mediaItemIndex:$positionMs")
            super.seekTo(mediaItemIndex, positionMs)
        }
    }

    private class MutableSource : SimpleBasePlayer(Looper.getMainLooper()) {
        val actions = mutableListOf<String>()
        var released = false
        private var sourceState = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(
                listOf("A", "B").map { station ->
                    MediaItemData.Builder(station).setMediaItem(
                        MediaItem.Builder().setMediaId(station).setUri("https://streams.example/$station")
                            .setMediaMetadata(MediaMetadata.Builder().setTitle("Station $station").build()).build()
                    ).setDurationUs(60_000_000).setIsSeekable(true).build()
                }
            )
            .setCurrentMediaItemIndex(0)
            .setPlaybackState(Player.STATE_READY)
            .setContentPositionMs(PositionSupplier.getConstant(12_345))
            .build()

        override fun getState() = sourceState

        fun updateMetadata(metadata: MediaMetadata) {
            sourceState = sourceState.buildUpon().setPlaylist(sourceState.timeline, sourceState.currentTracks, metadata).build()
            invalidateState()
        }

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            actions.add("playing:$playWhenReady")
            sourceState = sourceState.buildUpon().setPlayWhenReady(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST).build()
            return Futures.immediateVoidFuture()
        }

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            actions.add("seek:$mediaItemIndex:$positionMs")
            sourceState = sourceState.buildUpon().setCurrentMediaItemIndex(mediaItemIndex)
                .setContentPositionMs(if (positionMs == C.TIME_UNSET) 0 else positionMs).build()
            return Futures.immediateVoidFuture()
        }

        override fun handleRelease(): ListenableFuture<*> {
            released = true
            return Futures.immediateVoidFuture()
        }
    }
}
