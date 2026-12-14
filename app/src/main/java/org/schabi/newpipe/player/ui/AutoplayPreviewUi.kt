package org.schabi.newpipe.player.ui

import android.content.Context
import android.view.View
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.autoplay.AutoplaySession

/** Preview only the next automatic item. Manual queue entries do not acquire dismissal actions. */
object AutoplayPreviewUi {
    @JvmStatic
    fun available(player: Player?): Boolean = player?.autoplaySession?.preview() != null

    @JvmStatic
    fun bind(view: TextView, player: Player, queueVisible: Boolean) {
        val preview = player.autoplaySession.preview()?.takeIf { queueVisible }
        view.visibility = if (preview == null) View.GONE else View.VISIBLE
        view.text = preview?.let { view.context.getString(R.string.autoplay_next_item, it.next.title) }.orEmpty()
        view.contentDescription = preview?.let { "${view.text}. ${view.context.getString(it.reason.text)}" }
        view.setOnClickListener(
            if (preview == null) {
                null
            } else {
                View.OnClickListener {
                    val current = player.autoplaySession.preview() ?: return@OnClickListener
                    val dialog = dialog(PlayerPopupMenu.dialogContext(view), player, current)
                    AnchoredPlaybackDialog.show(view, dialog) { bind(view, player, queueVisible) }
                }
            }
        )
    }

    @JvmStatic
    fun show(context: Context, player: Player?) {
        val active = player ?: return
        val preview = active.autoplaySession.preview() ?: return
        dialog(context, active, preview).show()
    }

    private fun dialog(context: Context, player: Player, preview: AutoplaySession.Preview) = MaterialAlertDialogBuilder(context)
        .setTitle(R.string.autoplay_preview_title)
        .setMessage(
            context.getString(R.string.autoplay_next_item, preview.next.title) +
                "\n\n" + context.getString(preview.reason.text) +
                "\n\n" + context.getString(R.string.autoplay_feedback_scope)
        )
        .setPositiveButton(R.string.autoplay_preview_skip) { _, _ -> player.autoplaySession.dismissPreview(preview, false) }
        .setNeutralButton(R.string.autoplay_preview_not_interested) { _, _ -> player.autoplaySession.dismissPreview(preview, true) }
        .setNegativeButton(R.string.close, null)
        .create()
}
