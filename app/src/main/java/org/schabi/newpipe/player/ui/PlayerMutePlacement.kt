/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.content.SharedPreferences
import android.view.View
import androidx.preference.PreferenceManager
import org.schabi.newpipe.databinding.PlayerBinding

/** One preference controls all mute presentations; saved channel choices are independent. */
internal class PlayerMutePlacement(private val binding: PlayerBinding) : AutoCloseable {
    private val preferences = PreferenceManager.getDefaultSharedPreferences(binding.root.context)
    private var popup = binding.popupPlaybackActions.visibility == View.VISIBLE
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == KEY) apply(binding, popup)
    }

    init {
        preferences.registerOnSharedPreferenceChangeListener(listener)
        apply(binding, popup)
    }

    fun show(popup: Boolean) {
        this.popup = popup
        apply(binding, popup)
    }

    override fun close() = preferences.unregisterOnSharedPreferenceChangeListener(listener)

    companion object {
        const val KEY = "player_mute_placement"

        fun apply(binding: PlayerBinding, popup: Boolean) {
            val placement = PreferenceManager.getDefaultSharedPreferences(binding.root.context).getString(KEY, "fullscreen")
            val selected = when (placement) {
                "hidden" -> null
                "actions" -> binding.switchMute
                else -> if (popup) binding.popupMuteButton else binding.channelMuteButton
            }
            val buttons = listOf(binding.channelMuteButton, binding.popupMuteButton, binding.switchMute)
            val moveFocus = buttons.any { it !== selected && it.hasFocus() }
            buttons.forEach { it.visibility = if (it === selected) View.VISIBLE else View.GONE }
            if (moveFocus) {
                (selected?.takeIf { it.isShown && it.isFocusable } ?: binding.playPauseButton).requestFocus()
            }
        }
    }
}
