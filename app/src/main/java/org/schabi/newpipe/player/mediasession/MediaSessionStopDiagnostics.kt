/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasession

import android.util.Log
import androidx.media3.session.MediaSession
import org.schabi.newpipe.BuildConfig

/** Attributes explicit session stops without changing transport command handling. */
object MediaSessionStopDiagnostics {
    @Volatile
    var lastStop: String? = null
        private set

    fun clear() {
        lastStop = null
    }

    @JvmStatic
    fun record(session: MediaSession) {
        if (!BuildConfig.DEBUG) return
        val controller = session.controllerForCurrentRequest
        val attribution = if (controller == null) {
            "stop: no current controller"
        } else {
            "stop: package=${controller.packageName}, notification=${session.isMediaNotificationController(controller)}, " +
                "trusted=${controller.isTrusted}"
        }
        lastStop = attribution
        Log.d("SessionStop", attribution)
    }
}
