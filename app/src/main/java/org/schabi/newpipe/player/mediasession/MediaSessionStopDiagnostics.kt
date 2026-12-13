/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasession

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.media3.session.MediaSession
import org.schabi.newpipe.BuildConfig

/** Bounded debug-only context for explicit session stops; never changes command handling. */
object MediaSessionStopDiagnostics {
    private const val MAX_EVENTS = 24
    private val events = ArrayDeque<String>(MAX_EVENTS)

    @Volatile
    var lastStop: String? = null
        private set

    @Synchronized
    fun clear() {
        events.clear()
        lastStop = null
    }

    /** Retain preceding player teardown events while starting a new playback assertion. */
    @Synchronized
    fun clearStop() {
        lastStop = null
    }

    @JvmStatic
    @Synchronized
    fun recordNotification(event: String, owner: Any) {
        if (!BuildConfig.DEBUG) return
        append("$event owner=${System.identityHashCode(owner)}")
    }

    @JvmStatic
    @Synchronized
    @Suppress("DEPRECATION")
    fun recordMediaButton(intent: Intent, session: MediaSession, controller: MediaSession.ControllerInfo) {
        if (!BuildConfig.DEBUG) return
        val key = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return
        append(
            "media-key code=${key.keyCode} action=${key.action} " +
                "notification=${session.isMediaNotificationController(controller)} trusted=${controller.isTrusted}"
        )
    }

    @JvmStatic
    @Synchronized
    fun record(session: MediaSession, owner: Any) {
        if (!BuildConfig.DEBUG) return
        val controller = session.controllerForCurrentRequest
        val attribution = if (controller == null) {
            "stop: no current controller"
        } else {
            "stop: package=${controller.packageName}, notification=${session.isMediaNotificationController(controller)}, " +
                "trusted=${controller.isTrusted}"
        }
        append("session-stop owner=${System.identityHashCode(owner)}")
        lastStop = "$attribution; recent=${events.joinToString(" | ")}"
        Log.d("SessionStop", lastStop.orEmpty())
    }

    private fun append(event: String) {
        if (events.size == MAX_EVENTS) events.removeFirst()
        events.addLast("${SystemClock.elapsedRealtime()}: $event")
    }
}
