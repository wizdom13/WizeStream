/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.recommendations

import android.content.Context
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Maybe
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.local.playlist.LocalLikeSource
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

/** Verifies local media away from playback callbacks; one selected item owns one initial signal. */
internal class DownloadedWatchSession(
    private val context: Context,
    private val tracker: RecommendationWatchTracker,
    private val isCurrent: (PlayQueueItem) -> Boolean,
    private val resolve: (Context, PlayQueueItem) -> LocalLikeSource? = LocalLikeSource::downloaded,
    private val worker: Scheduler = Schedulers.io(),
    private val main: Scheduler = AndroidSchedulers.mainThread()
) {
    private var item: PlayQueueItem? = null
    private var profileId = ""
    private var privacyTicket = -1L
    private var token: RecommendationWorkDispatcher.LearningToken? = null
    private var load: Disposable? = null
    private var generation = 0
    private var attempted = false
    private var started = false

    fun start(value: PlayQueueItem) {
        if (!value.isLocalMedia || !prepare(value)) return
        val currentGeneration = ++generation
        load = Maybe.fromCallable { resolve(context, value) }
            .subscribeOn(worker).observeOn(main)
            .subscribe({ source -> accept(value, source, currentGeneration) }, { /* Missing, replaced or unreadable files do not teach a provider identity. */ })
    }

    /** Online queue entries keep their provider identity when playback chooses a downloaded copy. */
    fun start(value: PlayQueueItem, source: LocalLikeSource) {
        if (value.isLocalMedia || !prepare(value)) return
        accept(value, source, ++generation)
    }

    private fun prepare(value: PlayQueueItem): Boolean {
        val selectedProfile = ProfileManager.getActiveProfileId(context)
        if (value !== item || selectedProfile != profileId) {
            clear()
            item = value
            profileId = selectedProfile
            privacyTicket = IncognitoMode.capturePublicSession(context)
            token = if (PreferenceManager.getDefaultSharedPreferences(context)
                    .getBoolean(context.getString(R.string.enable_watch_history_key), true)
            ) {
                RecommendationWorkDispatcher.captureLearningToken(context, profileId)
            } else {
                null
            }
        }
        if (attempted || !IncognitoMode.isPublicSessionCurrent(context, privacyTicket)) return false
        attempted = true
        return true
    }

    private fun accept(value: PlayQueueItem, source: LocalLikeSource, currentGeneration: Int) {
        if (currentGeneration != generation || value !== item || !isCurrent(value) ||
            !IncognitoMode.isPublicSessionCurrent(context, privacyTicket) ||
            ProfileManager.getActiveProfileId(context) != profileId
        ) {
            return
        }
        val info = source.info()
        if (started) tracker.resume(info, profileId) else tracker.startCaptured(info, profileId, token)
        started = true
    }

    fun suspend() {
        generation++
        load?.dispose()
        load = null
        attempted = false
        tracker.stop()
    }

    fun clear() {
        suspend()
        item = null
        profileId = ""
        privacyTicket = -1L
        token = null
        started = false
    }
}
