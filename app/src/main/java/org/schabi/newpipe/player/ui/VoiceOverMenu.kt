/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.content.Context
import android.view.Menu
import android.view.View
import java.util.Locale
import org.schabi.newpipe.R
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.voiceover.VoiceOverPhase
import org.schabi.newpipe.util.Localization

/** Uses distinct resource IDs/groups so voice actions can never become native track indexes. */
object VoiceOverMenu {
    @JvmStatic
    fun available(player: Player): Boolean = player.hasVoiceOverSession || player.currentVoiceOverTarget != null

    @JvmStatic
    fun add(menu: Menu, anchor: View, player: Player) {
        menu.removeGroup(R.id.voice_over_menu_group)
        if (!available(player)) return
        val state = player.voiceOver.state.value
        menu.add(R.id.voice_over_menu_group, R.id.voice_over_translation, Menu.NONE, label(anchor.context, player))
            .setOnMenuItemClickListener {
                if (player.voiceOver.hasSession) {
                    VoiceOverDialog.showStatus(anchor, player)
                } else {
                    VoiceOverDialog.showConfiguration(anchor, player)
                }
                true
            }
        if (state.isRequesting || player.voiceOver.isPlaybackActive) {
            menu.add(R.id.voice_over_menu_group, R.id.voice_over_stop, Menu.NONE, R.string.voice_over_stop)
                .setOnMenuItemClickListener {
                    player.voiceOver.stop()
                    true
                }
        }
    }

    @JvmStatic
    fun label(context: Context, player: Player): String {
        val state = player.voiceOver.state.value
        return when {
            state.isRequesting -> context.getString(R.string.voice_over_waiting)

            player.voiceOver.isPlaybackActive -> context.getString(
                R.string.voice_over_active,
                languageName(state.request?.targetLanguage ?: "en")
            )

            state.phase != VoiceOverPhase.IDLE -> context.getString(R.string.voice_over_unavailable)

            else -> context.getString(R.string.voice_over_title)
        }
    }

    internal fun languageName(code: String): String = Locale.forLanguageTag(code).getDisplayLanguage(Localization.getAppLocale())
}
