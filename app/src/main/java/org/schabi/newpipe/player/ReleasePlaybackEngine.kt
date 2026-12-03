/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player

import androidx.media3.exoplayer.ExoPlayer

/** Retire the focus listener while its engine is valid, and release even if stop fails. */
internal fun releasePlaybackEngine(engine: ExoPlayer?, retireAudioFocus: () -> Unit) {
    try {
        retireAudioFocus()
    } finally {
        if (engine != null) {
            try {
                engine.stop()
            } finally {
                engine.release()
            }
        }
    }
}
