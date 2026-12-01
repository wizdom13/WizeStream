/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.view.View
import androidx.appcompat.app.AppCompatActivity
import java.util.Optional
import java.util.function.Supplier
import org.schabi.newpipe.cast.FCastManager
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.player.Player

/** The TV action opens receiver discovery; trusted WizeStream peers have their own action. */
class TvCastControl internal constructor(
    private val button: View,
    private val available: (StreamInfo) -> Boolean,
    private val openPicker: (StreamInfo) -> Unit
) : AutoCloseable {
    private var info: StreamInfo? = null
    private var closed = false

    init {
        button.setOnClickListener {
            info?.takeIf(available)?.let(openPicker)
        }
        update(null)
    }

    fun update(current: StreamInfo?) {
        if (closed) return
        info = current
        button.visibility = if (current != null && available(current)) View.VISIBLE else View.GONE
    }

    override fun close() {
        closed = true
        info = null
        button.setOnClickListener(null)
        button.visibility = View.GONE
    }

    companion object {
        @JvmStatic
        fun forMainPlayer(
            button: View,
            player: Player,
            parentActivity: Supplier<Optional<AppCompatActivity>>
        ): TvCastControl = TvCastControl(
            button,
            { FCastManager.canShowDevicePicker(button.context, it) },
            { info ->
                parentActivity.get().ifPresent { activity ->
                    FCastManager.showDevicePicker(activity, info, player)
                }
            }
        )
    }
}
