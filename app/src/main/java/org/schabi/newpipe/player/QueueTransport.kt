/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.view.View
import androidx.core.view.ViewCompat
import androidx.media3.common.Player as MediaPlayer
import kotlin.math.roundToInt
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.QueueTransportBinding

internal object QueueTransport {
    @JvmStatic
    fun updatePlayback(binding: QueueTransportBinding, state: Int) {
        val action = when (state) {
            Player.STATE_PAUSED -> R.drawable.ic_play_arrow to R.string.play
            Player.STATE_PLAYING -> R.drawable.ic_pause to R.string.pause
            Player.STATE_COMPLETED -> R.drawable.ic_replay to R.string.replay
            else -> null
        }
        binding.controlProgressBar.visibility = if (action == null) View.VISIBLE else View.GONE
        binding.controlPlayPause.apply {
            isEnabled = action != null
            visibility = if (action == null) View.INVISIBLE else View.VISIBLE
            if (action != null) {
                setIconResource(action.first)
                contentDescription = context.getString(action.second)
                val radius = if (state == Player.STATE_PLAYING) 18 else 28
                cornerRadius = (resources.displayMetrics.density * radius).roundToInt()
            }
        }
    }

    @JvmStatic
    fun updateModes(binding: QueueTransportBinding, repeat: Int, shuffled: Boolean) {
        binding.controlRepeat.apply {
            isActivated = repeat != MediaPlayer.REPEAT_MODE_OFF
            val single = repeat == MediaPlayer.REPEAT_MODE_ONE
            setIconResource(if (single) androidx.media3.ui.R.drawable.exo_legacy_controls_repeat_one else R.drawable.ic_repeat)
            val description = when (repeat) {
                MediaPlayer.REPEAT_MODE_ONE -> R.string.queue_repeat_one
                MediaPlayer.REPEAT_MODE_ALL -> R.string.queue_repeat_all
                else -> R.string.off
            }
            ViewCompat.setStateDescription(this, context.getString(description))
        }
        binding.controlShuffle.apply {
            isActivated = shuffled
            ViewCompat.setStateDescription(this, context.getString(if (shuffled) R.string.on else R.string.off))
        }
    }
}
