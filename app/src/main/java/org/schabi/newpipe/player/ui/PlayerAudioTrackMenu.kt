/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.view.Menu
import android.view.View
import android.widget.TextView
import org.schabi.newpipe.R
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.util.Localization

/** Binds native tracks and optional voice translation to the main/popup audio control. */
object PlayerAudioTrackMenu {
    @JvmStatic
    fun bind(menu: Menu, nativeGroup: Int, anchor: TextView, player: Player, showAll: Boolean, expand: Runnable) {
        menu.removeGroup(nativeGroup)
        menu.removeGroup(R.id.voice_over_menu_group)
        val streams = player.currentMetadata?.maybeAudioTrack?.orElse(null)?.audioStreams.orEmpty()
        if (streams.size < 2 && !VoiceOverMenu.available(player)) {
            anchor.visibility = View.GONE
            return
        }
        PlaybackLanguageMenu.audio(anchor.context, menu, nativeGroup, streams, showAll, expand)
        VoiceOverMenu.add(menu, anchor, player)
        anchor.text = if (player.hasVoiceOverSession) {
            VoiceOverMenu.label(anchor.context, player)
        } else {
            player.selectedAudioStream.map { Localization.audioTrackName(anchor.context, it) }
                .orElse(anchor.context.getString(R.string.voice_over_audio_menu_title))
        }
        anchor.visibility = View.VISIBLE
    }
}
