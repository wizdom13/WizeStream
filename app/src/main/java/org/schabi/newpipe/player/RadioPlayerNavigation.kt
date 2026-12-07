/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.content.Context
import android.content.Intent
import androidx.annotation.MainThread
import java.lang.ref.WeakReference
import java.util.UUID
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.fragments.detail.VideoDetailFragment
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper

/** Reveal the existing radio detail sheet; radio remains an audio-only playback session. */
internal object RadioPlayerNavigation {
    private const val EXTRA_REQUEST = "org.schabi.newpipe.radio.RETURN_TO_PLAYER"

    // At most one in-process request. No station URL, queue serialization or saved profile data.
    private val pending = RequestSlot()

    @JvmStatic
    fun canOpen(player: Player?): Boolean {
        val queue = player?.playQueue ?: return false
        return player.audioPlayerSelected() && !player.exoPlayerIsNull() &&
            player.service.player === player && !queue.isDisposed && queue.item?.isRadio == true
    }

    @JvmStatic
    @MainThread
    fun open(context: Context, player: Player) {
        val request = Request.capture(ProfileManager.getActiveProfileId(context), player) ?: return
        pending.put(request)
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_REQUEST, request.token)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
    }

    @JvmStatic
    fun isRequest(intent: Intent?): Boolean = intent?.hasExtra(EXTRA_REQUEST) == true

    @JvmStatic
    @MainThread
    fun handleIntent(activity: MainActivity, intent: Intent): Boolean {
        if (!isRequest(intent)) return false
        val token = intent.getStringExtra(EXTRA_REQUEST)
        intent.removeExtra(EXTRA_REQUEST)
        val request = pending.take(token) ?: return true
        val manager = activity.supportFragmentManager
        fun current(): Boolean = !activity.isFinishing && !activity.isDestroyed &&
            !manager.isStateSaved && request.isCurrent(ProfileManager.getActiveProfileId(activity))

        if (!current()) return true
        val existing = manager.findFragmentById(R.id.fragment_player_holder)
        if (existing is VideoDetailFragment && existing.showForPlaybackSelection()) return true

        // A cold activity may not have installed its mini-player yet. Attach the usual detail
        // fragment in its collapsed state, then reveal it only if the captured session survives.
        if (existing == null) {
            val detail = VideoDetailFragment.getInstanceInCollapsedState()
            detail.setAutoPlay(false)
            manager.beginTransaction()
                .setReorderingAllowed(true)
                .replace(R.id.fragment_player_holder, detail)
                .runOnCommit {
                    if (current()) {
                        NavigationHelper.sendPlayerStartedEvent(activity)
                        detail.showForPlaybackSelection()
                    }
                }
                .commit()
        }
        return true
    }

    internal class Request private constructor(
        val token: String,
        private val profileId: String,
        player: Player,
        queue: PlayQueue,
        item: PlayQueueItem
    ) {
        private val playerRef = WeakReference(player)
        private val queueRef = WeakReference(queue)
        private val itemRef = WeakReference(item)

        fun isCurrent(activeProfileId: String): Boolean {
            val player = playerRef.get() ?: return false
            val queue = queueRef.get() ?: return false
            val item = itemRef.get() ?: return false
            return activeProfileId == profileId && canOpen(player) &&
                player.playQueue === queue && queue.item === item
        }

        companion object {
            fun capture(profileId: String, player: Player): Request? {
                if (!canOpen(player)) return null
                val queue = player.playQueue ?: return null
                val item = queue.item ?: return null
                return Request(UUID.randomUUID().toString(), profileId, player, queue, item)
                    .takeIf { it.isCurrent(profileId) }
            }
        }
    }

    internal class RequestSlot {
        private var request: Request? = null

        fun put(next: Request) {
            request = next
        }

        fun take(token: String?): Request? {
            val next = request?.takeIf { it.token == token } ?: return null
            request = null
            return next
        }
    }
}
