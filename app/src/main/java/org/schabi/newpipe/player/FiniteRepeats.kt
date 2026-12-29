// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player

internal val Player.restorableRepeatMode: Int
    get() = if (hasFiniteRepeat) androidx.media3.common.Player.REPEAT_MODE_OFF else repeatMode

internal class FiniteRepeats {
    var remaining = 0
        private set

    fun start(extraPlays: Int) {
        require(extraPlays in 1..999)
        remaining = extraPlays
    }

    /** True only on the transition into the last requested replay. */
    fun consume(): Boolean {
        if (remaining == 0) return false
        remaining--
        return remaining == 0
    }

    fun clear() {
        remaining = 0
    }
}
