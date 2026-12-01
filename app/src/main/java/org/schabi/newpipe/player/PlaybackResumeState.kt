/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import org.schabi.newpipe.database.stream.model.LiveResumeEntity
import org.schabi.newpipe.database.stream.model.StreamStateEntity

internal sealed interface PlaybackResumeState {
    data class OnDemand(val state: StreamStateEntity) : PlaybackResumeState
    data class Live(val checkpoint: LiveResumeEntity, val historyGeneration: Long) : PlaybackResumeState
}
