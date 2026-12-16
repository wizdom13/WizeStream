/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.recovery

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.core.content.ContextCompat
import org.schabi.newpipe.R
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.PlayerIntentType
import org.schabi.newpipe.player.PlayerService
import org.schabi.newpipe.player.PlayerType
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ServiceVisibility

/** A private foreground launch surface for Android's media foreground-service restrictions. */
class QuickPlaybackActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var request: QuickPlaybackRequests.Request? = null
    private var resumed = false
    private var started = false
    private var dispatched = false
    private val timeout = Runnable { unavailable() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        request = QuickPlaybackRequests.claim(this, intent.getStringExtra(QuickPlaybackRequests.ACTIVITY_TOKEN))
        if (request == null) {
            finish()
            return
        }
        setContentView(
            FrameLayout(this).apply {
                addView(
                    ProgressBar(context).apply { contentDescription = getString(R.string.quick_playback_resume) },
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
                )
            }
        )
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        val owner = request ?: return
        if (started) return
        if (!valid(owner)) {
            unavailable()
            return
        }
        started = true
        handler.postDelayed(timeout, 10_000)
        QueueRecovery.load(applicationContext, owner.profileId) { snapshots ->
            if (!valid(owner)) return@load
            val snapshot = snapshots.firstOrNull() ?: return@load unavailable()
            // A windowed History selection can include services outside its loaded page.
            // Until every future page is visibility-qualified, use the in-app recovery UI.
            if (snapshot.history != null) return@load unavailable()
            val allowedServices = ServiceVisibility.visibleServices(this).mapTo(hashSetOf()) { it.serviceId }
            if (snapshot.entries.any { !it.local && it.service !in allowedServices }) return@load unavailable()
            val playback = NavigationHelper.getPlayerIntent(this, PlayerService::class.java, snapshot.queue(), PlayerIntentType.AllOthers)
                .putExtra(Player.PLAYER_TYPE, PlayerType.AUDIO)
                .putExtra(Player.PLAY_WHEN_READY, true)
                .putExtra(QueueRecovery.RESTORE_EXTRA, true)
            if (!QuickPlaybackRequests.attach(this, owner, playback)) return@load unavailable()
            try {
                ContextCompat.startForegroundService(this, playback)
                dispatched = true
                finish()
            } catch (_: RuntimeException) {
                unavailable()
            }
        }
    }

    private fun valid(owner: QuickPlaybackRequests.Request): Boolean = resumed && !isFinishing && !isDestroyed && QuickPlaybackRequests.current(this, owner) &&
        QuickPlaybackRequests.unlocked(this)

    private fun unavailable() {
        if (isFinishing || isDestroyed) return
        request?.let(QuickPlaybackRequests::cancel)
        Toast.makeText(this, R.string.quick_playback_unavailable, Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(timeout)
        if (!dispatched) request?.let(QuickPlaybackRequests::cancel)
        super.onPause()
        if (!isFinishing) finish()
    }

    override fun onDestroy() {
        handler.removeCallbacks(timeout)
        if (!dispatched) request?.let(QuickPlaybackRequests::cancel)
        request = null
        super.onDestroy()
    }
}
