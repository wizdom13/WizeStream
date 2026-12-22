package org.schabi.newpipe.player.ui

import android.view.View
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R

/** Scoped to one chat dialog view. Leave status, retry, recording feedback and close available. */
internal class LiveChatOverlayControls(root: View) {
    private val settings = root.findViewById<View>(R.id.liveChatOverlaySettings)
    private val prefs = PreferenceManager.getDefaultSharedPreferences(root.context)
    private val buttons = listOf(R.id.liveChatCapture, R.id.liveChatMore).map { root.findViewById<View>(it) }
    private val layers = listOf(
        root,
        root.findViewById<View>(R.id.fullscreenCommentsBody),
        root.findViewById<View>(R.id.liveChatPanelRoot),
        root.findViewById<View>(R.id.liveChatHeader)
    ).map { it.background.mutate() to it.background.alpha }
    private var active = false

    init {
        settings.setOnClickListener { anchor ->
            val popup = PopupMenu(anchor.context, anchor)
            popup.menu.add(R.string.live_chat_overlay_hide_buttons).apply {
                isCheckable = true
                isChecked = prefs.getBoolean(HIDE_BUTTONS, true)
                setOnMenuItemClickListener {
                    prefs.edit { putBoolean(HIDE_BUTTONS, !it.isChecked) }
                    render()
                    true
                }
            }
            for (percent in 0..100 step 25) {
                val label = anchor.context.getString(R.string.live_chat_overlay_opacity, percent)
                popup.menu.add(1, percent + 1, percent, label).apply {
                    isChecked = percent == prefs.getInt(OPACITY, 50)
                    setOnMenuItemClickListener {
                        prefs.edit { putInt(OPACITY, percent) }
                        render()
                        true
                    }
                }
            }
            popup.menu.setGroupCheckable(1, true, true)
            popup.show()
        }
    }

    fun setOverlay(enabled: Boolean) {
        if (active == enabled) return
        active = enabled
        render()
    }

    private fun render() {
        settings.isVisible = active
        val hide = active && prefs.getBoolean(HIDE_BUTTONS, true)
        buttons.forEach { it.isVisible = !hide }
        // Draw one translucent surface. Stacking translucent backgrounds compounds opacity.
        val opacity = prefs.getInt(OPACITY, 50).coerceIn(0, 100)
        layers.forEachIndexed { index, (background, original) ->
            background.alpha = when {
                !active -> original
                index == 0 -> (original * opacity + 50) / 100
                else -> 0
            }
        }
    }

    private companion object {
        const val HIDE_BUTTONS = "live_chat_overlay_hide_buttons"
        const val OPACITY = "live_chat_overlay_opacity"
    }
}
