package org.schabi.newpipe.player.ui

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import kotlin.math.roundToInt
import org.schabi.newpipe.R
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.helper.PlayerHelper

internal object QuickSpeedSheet {
    val speeds = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 3.5f, 4f)

    fun tick(speed: Float) = (speed * 20).roundToInt().coerceIn(5, 80)

    @JvmStatic
    fun show(activity: Context, player: Player, advanced: Runnable) {
        val sheet = BottomSheetDialog(activity)
        val context = sheet.context
        val padding = (16 * context.resources.displayMetrics.density).roundToInt()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        val title = context.getString(R.string.playback_speed_control)
        val current = TextView(context).apply {
            textSize = 18f
            gravity = Gravity.CENTER
        }
        content.addView(current)
        val buttons = mutableMapOf<Float, MaterialButton>()
        fun display(speed: Float) {
            current.text = listOf(title, PlayerHelper.formatSpeed(speed.toDouble())).joinToString("  ")
            buttons.forEach { (value, button) ->
                button.isChecked = value == speed
                button.strokeWidth = if (value == speed) padding / 4 else padding / 12
            }
        }

        fun applySpeed(speed: Float) {
            player.setPlaybackParameters(speed, player.playbackPitch, player.playbackSkipSilence)
        }

        content.addView(
            speedControls(context, player.playbackSpeed) { speed ->
                display(speed)
                applySpeed(speed)
            }
        )
        val columns = if (context.resources.configuration.fontScale > 1.3f) 2 else 4
        for (group in speeds.chunked(columns)) {
            val row = LinearLayout(context)
            content.addView(row)
            for (speed in group) {
                val button = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = PlayerHelper.formatSpeed(speed.toDouble())
                    isCheckable = true
                    setPaddingRelative(0, padding / 2, 0, padding / 2)
                    setOnClickListener {
                        applySpeed(speed)
                        sheet.dismiss()
                    }
                }
                buttons[speed] = button
                row.addView(button, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        display(player.playbackSpeed)
        val more = MaterialButton(context).apply {
            setText(R.string.quick_speed_advanced)
            setOnClickListener {
                sheet.dismiss()
                advanced.run()
            }
        }
        content.addView(more)
        installControls(sheet, content)
        sheet.show()
    }

    internal fun speedControls(context: Context, initial: Float, change: (Float) -> Unit): LinearLayout {
        val slider = Slider(context).apply {
            contentDescription = context.getString(R.string.playback_speed_control)
            valueFrom = 5f
            valueTo = 80f
            stepSize = 1f
            value = tick(initial).toFloat()
            setTickVisible(false)
            setLabelFormatter { PlayerHelper.formatSpeed(it / 20.0) }
        }

        val target = (48 * context.resources.displayMetrics.density).roundToInt()
        fun step(delta: Int, label: Int) = MaterialButton(context).apply {
            text = if (delta < 0) "−" else "+"
            contentDescription = context.getString(label)
            setPadding(0, 0, 0, 0)
            setOnClickListener {
                slider.value = (slider.value + delta).coerceIn(slider.valueFrom, slider.valueTo)
            }
        }

        val decrease = step(-1, R.string.quick_speed_decrease)
        val increase = step(1, R.string.quick_speed_increase)
        fun updateBounds() {
            decrease.isEnabled = slider.value > slider.valueFrom
            increase.isEnabled = slider.value < slider.valueTo
        }
        updateBounds()
        slider.addOnChangeListener { _, progress, _ ->
            updateBounds()
            change(progress / 20f)
        }
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(decrease, target, target)
            addView(slider, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(increase, target, target)
        }
    }

    internal fun installControls(sheet: BottomSheetDialog, content: LinearLayout) {
        // Material's automatic peek height can collapse to a narrow strip in landscape.
        sheet.setContentView(NestedScrollView(sheet.context).apply { addView(content) })
        sheet.behavior.apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
    }
}
