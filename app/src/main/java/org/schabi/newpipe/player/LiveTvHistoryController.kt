/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import android.content.Context
import io.reactivex.rxjava3.core.Maybe
import io.reactivex.rxjava3.disposables.CompositeDisposable
import org.schabi.newpipe.local.history.HistoryRecordManager
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

/** Counts a channel visit only after playback starts, retaining it through buffering and recovery. */
internal class LiveTvHistoryController(
    context: Context,
    private val updates: CompositeDisposable,
    private val activeProfile: () -> String = { ProfileManager.getActiveProfileId(context) },
    private val record: (PlayQueueItem, String) -> Maybe<Long> = { item, profileId ->
        HistoryRecordManager(context, profileId).onViewed(item)
    }
) {
    private var channel: PlayQueueItem? = null
    private var profile: String? = null
    private var handled = false

    fun onPlayback(selected: PlayQueueItem?, loaded: PlayQueueItem?, playing: Boolean) {
        val current = selected?.takeIf { it.isLiveTv }
        if (current == null) {
            clear()
            return
        }
        val profileId = activeProfile()
        if (current !== channel || profileId != profile) {
            channel = current
            profile = profileId
            handled = false
        }
        if (loaded !== current || !playing || handled) return

        // A visit suppressed by privacy settings must not be added later when those settings change.
        handled = true
        updates.add(record(current, profileId).onErrorComplete().subscribe())
    }

    fun clear() {
        channel = null
        profile = null
        handled = false
    }
}
