/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.PlayerService

/** A dismissed detail can follow new playback, but not a retired service's callbacks. */
internal object DetailPlayerConnection {
    @JvmStatic
    fun accepts(player: Player, service: PlayerService?, dismissed: Boolean): Boolean = !dismissed || service?.player === player && player.playQueue?.isDisposed != true
}
