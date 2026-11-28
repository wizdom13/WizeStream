/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.Intent
import android.view.ViewTreeObserver
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.util.KEY_LINK_TYPE
import org.schabi.newpipe.util.KEY_OPEN_SEARCH

/** Lifecycle-aware prompts leave playback, external intents, and existing dialogs uninterrupted. */
class PluginUpdatePromptController(private val activity: AppCompatActivity) : DefaultLifecycleObserver {
    private var launchIntent = activity.intent
    private var state = PluginUpdateCoordinator.state(activity)
    private val attempt = Runnable { maybeShow() }
    private val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { focused -> if (focused) schedulePrompt() }

    init {
        activity.lifecycle.addObserver(this)
        activity.window.decorView.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
        PluginUpdateCoordinator.observe(activity).observe(activity) {
            state = it
            schedulePrompt()
        }
    }

    fun onNewIntent(intent: Intent) {
        launchIntent = intent
        schedulePrompt()
    }

    override fun onResume(owner: LifecycleOwner) {
        PluginUpdateCoordinator.onAppLaunch(activity)
        state = PluginUpdateCoordinator.state(activity)
        schedulePrompt()
    }

    override fun onPause(owner: LifecycleOwner) {
        activity.window.decorView.removeCallbacks(attempt)
    }

    override fun onDestroy(owner: LifecycleOwner) {
        activity.window.decorView.removeCallbacks(attempt)
        activity.window.decorView.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
    }

    private fun schedulePrompt() {
        activity.window.decorView.removeCallbacks(attempt)
        activity.window.decorView.postDelayed(attempt, 1_500)
    }

    internal fun maybeShow() {
        val fragments = activity.supportFragmentManager
        val player = PlayerHolder.getInstance()
        val preparingPlayback = player.player.map {
            it.currentState == Player.STATE_PREFLIGHT || it.currentState == Player.STATE_BLOCKED ||
                it.currentState == Player.STATE_BUFFERING || it.currentState == Player.STATE_PAUSED_SEEK
        }.orElse(false)
        if (activity.isFinishing || activity.isDestroyed || fragments.isStateSaved ||
            !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !activity.hasWindowFocus() ||
            fragments.fragments.any { it is DialogFragment } || player.isPlaying || preparingPlayback || player.isMainPlayerFullscreen ||
            !PluginManager.isEnabled(activity) || !PluginManager.canManage(activity) ||
            (launchIntent.action != null && launchIntent.action != Intent.ACTION_MAIN) ||
            launchIntent.hasExtra(KEY_LINK_TYPE) || launchIntent.hasExtra(KEY_OPEN_SEARCH)
        ) {
            return
        }
        state = PluginUpdateCoordinator.state(activity)
        if (state.batch?.finished == true || state.batch == null &&
            PluginUpdateCoordinator.isAutomaticChecksEnabled(activity) && state.promptOffers.isNotEmpty()
        ) {
            PluginUpdateDialogFragment.show(fragments, automatic = true)
        }
    }
}
