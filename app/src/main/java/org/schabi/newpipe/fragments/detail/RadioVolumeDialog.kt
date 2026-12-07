/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import kotlin.math.roundToInt
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.DialogRadioVolumeBinding
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.boost.VolumeBoostController

/** Adjusts device/player volume and the existing shared player volume boost. */
internal class RadioVolumeDialog(
    private val context: Context,
    private val player: Player,
    private val isCurrent: () -> Boolean
) : AutoCloseable {
    private val independent = player.isIndependentPlayerVolumeEnabled
    private val reactor = player.audioReactor
    private val maximum = if (independent) 100 else reactor?.maxVolume ?: 0
    private val handler = Handler(Looper.getMainLooper())
    private var dialog: AlertDialog? = null
    private var dragging = false
    private var boostDragging = false
    private var refresh: Runnable? = null

    val isShowing: Boolean get() = dialog?.isShowing == true

    fun show(): Boolean {
        if (!available()) return false
        val builder = MaterialAlertDialogBuilder(context)
        val binding = DialogRadioVolumeBinding.inflate(LayoutInflater.from(builder.context))
        val slider = binding.radioVolumeSlider
        val label = context.getString(if (independent) R.string.radio_volume_player else R.string.radio_volume_device)
        binding.radioVolumeKind.text = label
        slider.contentDescription = label
        slider.valueTo = maximum.toFloat()
        slider.setLabelFormatter { percent(it) }
        val boost = binding.radioBoostSlider
        val gains = VolumeBoostController.supportedGainsMb
        boost.valueTo = gains.lastIndex.toFloat()
        fun boostLabel(gain: Int): String = if (gain == 0) {
            context.getString(R.string.off)
        } else {
            context.getString(R.string.volume_boost_level, gain / 100)
        }
        boost.setLabelFormatter { boostLabel(gains[it.roundToInt().coerceIn(gains.indices)]) }
        fun updateBoost() {
            binding.radioBoostControls.visibility = if (player.isVolumeBoostAvailable) View.VISIBLE else View.GONE
            val index = gains.indexOf(player.volumeBoostGainMb).coerceAtLeast(0)
            if (!boostDragging) boost.value = index.toFloat()
            binding.radioBoostValue.text = boostLabel(gains[index])
        }
        fun update() {
            val current = volume()
            if (!dragging) slider.value = current.toFloat()
            binding.radioVolumeValue.text = percent(current.toFloat())
            updateBoost()
        }
        update()
        slider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            if (!available()) {
                close()
                return@addOnChangeListener
            }
            try {
                if (independent) {
                    player.independentPlayerVolume = (value / maximum).coerceIn(0f, 1f)
                } else {
                    reactor?.volume = value.roundToInt().coerceIn(0, maximum)
                }
                update()
            } catch (_: SecurityException) {
                Toast.makeText(context, R.string.radio_volume_failed, Toast.LENGTH_SHORT).show()
                close()
            }
        }
        slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                dragging = true
            }

            override fun onStopTrackingTouch(slider: Slider) {
                dragging = false
                if (available()) update() else close()
            }
        })
        boost.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            if (!available() || !player.isVolumeBoostAvailable) {
                close()
                return@addOnChangeListener
            }
            player.volumeBoostGainMb = gains[value.roundToInt().coerceIn(gains.indices)]
            updateBoost()
        }
        boost.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                boostDragging = true
            }

            override fun onStopTrackingTouch(slider: Slider) {
                boostDragging = false
                if (available()) updateBoost() else close()
            }
        })
        val opened = builder
            .setTitle(R.string.volume)
            .setView(binding.root)
            .setPositiveButton(R.string.close, null)
            .create()
        val callback = object : Runnable {
            override fun run() {
                if (!isShowing) return
                if (!available()) {
                    close()
                    return
                }
                update()
                handler.postDelayed(this, 500)
            }
        }
        opened.setOnDismissListener {
            handler.removeCallbacks(callback)
            if (dialog === opened) dialog = null
            refresh = null
        }
        dialog = opened
        refresh = callback
        opened.show()
        handler.postDelayed(callback, 500)
        return true
    }

    override fun close() {
        refresh?.let(handler::removeCallbacks)
        refresh = null
        dialog?.dismiss()
        dialog = null
    }

    private fun available(): Boolean = maximum > 0 && isCurrent() && player.isIndependentPlayerVolumeEnabled == independent &&
        (independent || (reactor != null && player.audioReactor === reactor && reactor.maxVolume == maximum))

    private fun volume(): Int = if (independent) {
        ((player.independentPlayerVolume.takeIf(Float::isFinite) ?: 1f).coerceIn(0f, 1f) * maximum).roundToInt()
    } else {
        reactor?.volume?.coerceIn(0, maximum) ?: 0
    }

    private fun percent(value: Float) = context.getString(R.string.radio_volume_percent, (100 * value / maximum).roundToInt())
}
