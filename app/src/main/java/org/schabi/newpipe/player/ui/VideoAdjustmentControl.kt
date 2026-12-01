/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Dialog
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import java.util.Optional
import java.util.function.Supplier
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.video.VideoAdjustmentDialog
import org.schabi.newpipe.util.StreamTypeUtil

/** Keeps the video-only dialog tied to the current media and presentation, including late clicks. */
class VideoAdjustmentControl internal constructor(
    private val button: View,
    private val available: () -> Boolean,
    private val openDialog: () -> Dialog?
) : AutoCloseable {
    private var dialog: Dialog? = null
    private var closed = false

    init {
        button.setOnClickListener {
            refresh()
            if (!closed && button.visibility == View.VISIBLE && available() && dialog?.isShowing != true) {
                dialog = openDialog()
            }
        }
        refresh()
    }

    fun refresh() {
        if (closed) return
        val canAdjust = available()
        button.visibility = if (canAdjust) View.VISIBLE else View.GONE
        if (!canAdjust) dismiss()
    }

    private fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }

    override fun close() {
        closed = true
        dismiss()
        button.setOnClickListener(null)
        button.visibility = View.GONE
    }

    companion object {
        @JvmStatic
        fun forMainPlayer(
            button: View,
            player: Player,
            parentActivity: Supplier<Optional<AppCompatActivity>>
        ): VideoAdjustmentControl = VideoAdjustmentControl(
            button,
            {
                player.playbackPresentationMode.rendersVideo() &&
                    player.currentMetadata?.streamType?.let(StreamTypeUtil::isVideo) == true
            },
            { parentActivity.get().orElse(null)?.let { VideoAdjustmentDialog.show(it, player.videoAdjustments) } }
        )
    }
}
