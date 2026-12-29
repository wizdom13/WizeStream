// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.ui

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.PopupWindow
import android.widget.TextView
import androidx.media3.common.Player.REPEAT_MODE_ONE
import org.schabi.newpipe.R
import org.schabi.newpipe.player.Player

internal object RepeatPicker {
    @JvmStatic
    fun show(anchor: View, player: Player?): Boolean {
        val engine = player?.getExoPlayer() ?: return true
        val item = player.playQueue?.item ?: return true
        if (engine.isCurrentMediaItemLive || !anchor.isAttachedToWindow) return true
        val context = android.view.ContextThemeWrapper(anchor.context, android.R.style.Theme_Material)
        val count = NumberPicker(context).apply {
            minValue = 1
            maxValue = 999
            value = player.finiteRepeats.remaining.coerceAtLeast(1)
            wrapSelectorWheel = false
            contentDescription = context.getString(R.string.additional_plays)
        }
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            val inset = (12 * resources.displayMetrics.density).toInt()
            setPadding(inset, inset, inset, inset)
            setBackgroundResource(android.R.color.background_dark)
            addView(
                TextView(context).apply {
                    setText(R.string.additional_plays)
                    setTextColor(Color.WHITE)
                }
            )
            addView(count)
        }
        val popup = PopupWindow(panel, WRAP_CONTENT, WRAP_CONTENT, true).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
        }
        fun applyChoice(finite: Boolean) {
            count.clearFocus()
            popup.dismiss()
            if (player.getExoPlayer() !== engine || player.playQueue?.item !== item) return
            if (finite) player.finiteRepeats.start(count.value) else player.finiteRepeats.clear()
            engine.repeatMode = REPEAT_MODE_ONE
        }
        panel.addView(
            Button(context).apply {
                setText(android.R.string.ok)
                setOnClickListener { applyChoice(true) }
            }
        )
        panel.addView(
            Button(context).apply {
                setText(R.string.repeat_forever)
                setOnClickListener { applyChoice(false) }
            }
        )
        popup.showAsDropDown(anchor)
        return true
    }
}
