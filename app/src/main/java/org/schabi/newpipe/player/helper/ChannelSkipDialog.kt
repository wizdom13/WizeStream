package org.schabi.newpipe.player.helper

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.stream.StreamInfo

object ChannelSkipDialog {
    @JvmStatic
    fun show(context: Context, info: StreamInfo, onSaved: Runnable) {
        if (!ChannelSkipPreferences.isAvailable(info)) return
        show(context, info.serviceId, info.uploaderUrl ?: return, info.uploaderName.orEmpty(), onSaved)
    }

    @JvmStatic
    fun showForPodcast(context: Context, show: ChannelInfo) {
        if (ChannelSkipPreferences.isShow(show.serviceId, show.url)) {
            show(context, show.serviceId, show.url, show.name, Runnable {})
        }
    }

    private fun show(context: Context, service: Int, url: String, title: String, onSaved: Runnable) {
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
        }
        layout.addView(TextView(context).apply { text = context.getString(R.string.channel_skip_summary) })
        fun input(label: Int, value: Int): EditText {
            layout.addView(TextView(context).apply { setText(label) })
            return EditText(context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(value.toString())
                layout.addView(this)
            }
        }
        val start = input(R.string.channel_skip_start, ChannelSkipPreferences.read(context, service, url, ".start"))
        val end = input(R.string.channel_skip_end, ChannelSkipPreferences.read(context, service, url, ".end"))
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.channel_skip_title, title))
            .setView(layout)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val startValue = start.text.toString().toIntOrNull()
                val endValue = end.text.toString().toIntOrNull()
                val error = context.getString(R.string.channel_skip_invalid)
                start.error = if (startValue == null || startValue !in 0..ChannelSkipPreferences.MAX_SECONDS) error else null
                end.error = if (endValue == null || endValue !in 0..ChannelSkipPreferences.MAX_SECONDS) error else null
                if (start.error == null && end.error == null) {
                    ChannelSkipPreferences.save(context, service, url, startValue!!, endValue!!)
                    onSaved.run()
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }
}
