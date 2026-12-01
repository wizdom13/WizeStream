/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R

/** Fits both activity settings and the player service's attached-window dialogs. */
object PlayerAspectRatioUi {
    @JvmStatic
    fun bind(anchor: View) {
        anchor.contentDescription = anchor.context.getString(R.string.player_aspect_ratio_control_hint)
        anchor.setOnLongClickListener {
            show(it.context, it)
            true
        }
    }

    fun label(context: Context): String {
        val value = saved(context)
        return if (value == DisplayAspectRatio.ORIGINAL) context.getString(R.string.player_aspect_ratio_original) else value
    }

    fun show(context: Context, anchor: View? = null) {
        if (anchor != null && (!anchor.isAttachedToWindow || !anchor.isShown)) return
        val dialogContext = anchor?.let(PlayerPopupMenu::dialogContext) ?: context
        val current = saved(context)
        val labels = DisplayAspectRatio.presets.map {
            if (it == DisplayAspectRatio.ORIGINAL) context.getString(R.string.player_aspect_ratio_original) else it
        } + context.getString(R.string.player_aspect_ratio_custom)
        val selected = DisplayAspectRatio.presets.indexOf(current).takeIf { it >= 0 } ?: labels.lastIndex
        val dialog = MaterialAlertDialogBuilder(dialogContext)
            .setTitle(R.string.player_aspect_ratio_title)
            .setSingleChoiceItems(labels.toTypedArray(), selected) { choices, index ->
                choices.dismiss()
                if (index == labels.lastIndex) {
                    showCustom(context, dialogContext, anchor)
                } else {
                    save(context, DisplayAspectRatio.presets[index])
                }
            }
            .setNeutralButton(R.string.player_aspect_ratio_help) { _, _ ->
                showDialog(
                    MaterialAlertDialogBuilder(dialogContext).setTitle(R.string.player_aspect_ratio_title)
                        .setMessage(R.string.player_aspect_ratio_explanation)
                        .setPositiveButton(android.R.string.ok, null).create(),
                    anchor
                )
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
        showDialog(dialog, anchor)
    }

    private fun showCustom(context: Context, dialogContext: Context, anchor: View?) {
        val content = LinearLayout(dialogContext).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding / 2, padding, 0)
        }
        content.addView(TextView(dialogContext).apply { setText(R.string.player_aspect_ratio_custom_help) })
        val current = saved(context).takeUnless { it == DisplayAspectRatio.ORIGINAL } ?: "16:9"
        val parts = current.split(':')
        fun dimension(hint: Int, value: String) = EditText(dialogContext).apply {
            setHint(hint)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            filters = arrayOf(InputFilter.LengthFilter(12))
            setSingleLine()
            setText(value)
            content.addView(this)
        }
        val width = dimension(R.string.player_aspect_ratio_width, parts[0])
        val height = dimension(R.string.player_aspect_ratio_height, parts[1])
        val dialog = MaterialAlertDialogBuilder(dialogContext)
            .setTitle(R.string.player_aspect_ratio_custom)
            .setView(content)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = "${width.text.toString().trim()}:${height.text.toString().trim()}"
                if (DisplayAspectRatio.parse(value) == null) {
                    height.error = context.getString(R.string.player_aspect_ratio_invalid)
                } else {
                    save(context, value)
                    dialog.dismiss()
                }
            }
        }
        showDialog(dialog, anchor)
    }

    private fun saved(context: Context) = DisplayAspectRatio.sanitize(
        PreferenceManager.getDefaultSharedPreferences(context).getString(DisplayAspectRatio.KEY, DisplayAspectRatio.ORIGINAL)
    )

    private fun save(context: Context, value: String) {
        PreferenceManager.getDefaultSharedPreferences(context).edit().putString(DisplayAspectRatio.KEY, value).apply()
    }

    private fun showDialog(dialog: AlertDialog, anchor: View?) {
        var detach: View.OnAttachStateChangeListener? = null
        if (anchor != null) {
            val window = dialog.window ?: return
            if (!anchor.isAttachedToWindow || anchor.windowToken == null) return
            window.attributes = window.attributes.apply {
                type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG
                token = anchor.windowToken
            }
            detach = PlayerPopupMenu.detachListener(dialog::dismiss)
            anchor.addOnAttachStateChangeListener(detach)
            dialog.setOnDismissListener { anchor.removeOnAttachStateChangeListener(detach) }
        }
        try {
            dialog.show()
            org.schabi.newpipe.util.AppFonts.observeDialog(dialog)
        } catch (_: WindowManager.BadTokenException) {
            detach?.let { anchor?.removeOnAttachStateChangeListener(it) }
            dialog.dismiss()
        }
    }
}
