/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.content.SharedPreferences
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.playqueue.PlayQueue

/**
 * Automatic playback persistence stays private for the lifetime of a queue that
 * was started in, or entered, incognito. A new explicit queue can start public
 * playback again; an engine rebuild using the same queue cannot.
 */
internal class PlaybackHistoryPrivacy(private val preferences: SharedPreferences) {
    private var queue: PlayQueue? = null
    private var suppressed = true
    private var ticket = -1L

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == IncognitoMode.KEY) observePrivacy()
    }

    init {
        preferences.registerOnSharedPreferenceChangeListener(listener)
    }

    @Synchronized
    fun bind(value: PlayQueue) {
        if (queue !== value) {
            queue = value
            ticket = IncognitoMode.capturePublicSession(preferences)
            suppressed = !IncognitoMode.isPublicSessionCurrent(preferences, ticket)
        } else {
            observePrivacy()
        }
    }

    @Synchronized
    fun isPrivate(value: PlayQueue?): Boolean {
        observePrivacy()
        return value == null || queue !== value || suppressed
    }

    @Synchronized
    private fun observePrivacy() {
        if (!IncognitoMode.isPublicSessionCurrent(preferences, ticket)) suppressed = true
    }

    @Synchronized
    fun close() {
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
        queue = null
        suppressed = true
    }
}
