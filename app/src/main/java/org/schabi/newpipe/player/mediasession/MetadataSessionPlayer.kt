/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasession

import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** Publishes resolved now-playing metadata and its events without changing the playback source. */
class MetadataSessionPlayer private constructor(
    private val delegate: SessionDelegate,
    private val metadataResolver: MetadataResolver,
    private val browserPlayer: Player?
) : ForwardingSimpleBasePlayer(delegate), AutoCloseable {
    fun interface MetadataResolver {
        fun resolve(base: MediaMetadata): MediaMetadata
    }

    constructor(player: Player, metadataResolver: MetadataResolver) : this(SessionDelegate(player), metadataResolver, null)

    constructor(player: Player, browserPlayer: Player, metadataResolver: MetadataResolver) :
        this(SessionDelegate(player), metadataResolver, browserPlayer)

    private var closed = false

    override fun getState(): State {
        val state = super.getState()
        if (state.timeline.isEmpty || !state.availableCommands.contains(Player.COMMAND_GET_METADATA)) return state
        return state.buildUpon()
            .setPlaylist(state.timeline, state.currentTracks, metadataResolver.resolve(state.currentMetadata))
            .build()
    }

    fun refreshMetadata() {
        if (!closed) invalidateState()
    }

    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long
    ): ListenableFuture<*> {
        // Only the browser preparer can resolve library IDs into playable queue entries.
        val browser = browserPlayer
        val librarySelection = mediaItems.isNotEmpty() && mediaItems.all {
            it.localConfiguration == null &&
                (it.mediaId.isNotBlank() || !it.requestMetadata.searchQuery.isNullOrBlank())
        }
        if (browser == null || !librarySelection) {
            return super.handleSetMediaItems(mediaItems, startIndex, startPositionMs)
        }
        browser.playWhenReady = true
        browser.setMediaItems(mediaItems, if (startIndex == C.INDEX_UNSET) 0 else startIndex, startPositionMs)
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        // The transport delegate routes play/pause through WizeStream's queue and UI behavior.
        if (playWhenReady) delegate.play() else delegate.pause()
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        closed = true
        delegate.detach()
        return Futures.immediateVoidFuture()
    }

    override fun close() {
        if (closed) return
        closed = true
        // Detach even if the delegate currently omits COMMAND_RELEASE. The playback service owns
        // the underlying engine; removing the session wrapper must never stop or release it.
        delegate.detach()
        release()
    }

    /** Owns only listeners added by this wrapper, not listeners already registered by playback. */
    private class SessionDelegate(player: Player) : ForwardingPlayer(player) {
        private val ownedListeners = linkedSetOf<Player.Listener>()

        override fun addListener(listener: Player.Listener) {
            ownedListeners.add(listener)
            super.addListener(listener)
        }

        override fun removeListener(listener: Player.Listener) {
            ownedListeners.remove(listener)
            super.removeListener(listener)
        }

        fun detach() {
            ownedListeners.toList().forEach(::removeListener)
        }
    }
}
