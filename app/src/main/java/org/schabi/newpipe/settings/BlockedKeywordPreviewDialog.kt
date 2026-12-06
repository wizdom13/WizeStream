/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.content.Context
import android.view.LayoutInflater
import android.widget.EditText
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.util.ContentBlockingHelper

/** A local rule preview: entered example text is neither persisted nor sent to a service. */
internal object BlockedKeywordPreviewDialog {
    @JvmStatic
    fun show(context: Context) {
        val builder = MaterialAlertDialogBuilder(context)
        val content = LayoutInflater.from(builder.context).inflate(R.layout.dialog_blocked_keyword_preview, null)
        val title = content.findViewById<EditText>(R.id.blocked_keyword_preview_video)
        val uploader = content.findViewById<EditText>(R.id.blocked_keyword_preview_uploader)
        val result = content.findViewById<TextView>(R.id.blocked_keyword_preview_result)
        val rules = ContentBlockingHelper.getRules(context, ContentBlockingHelper.Target.CHANNEL_PAGES)
        fun refresh() {
            val titleMatch = rules.firstTitleKeyword(title.text.toString())
            val uploaderMatch = rules.firstUploaderKeyword(uploader.text.toString())
            val lines = listOfNotNull(
                titleMatch?.let { context.getString(R.string.blocked_keywords_preview_title_match, it) },
                uploaderMatch?.let { context.getString(R.string.blocked_keywords_preview_uploader_match, it) }
            )
            result.text = lines.joinToString("\n").ifEmpty { context.getString(R.string.blocked_keywords_preview_no_match) }
        }
        title.doAfterTextChanged { refresh() }
        uploader.doAfterTextChanged { refresh() }
        refresh()
        builder.setTitle(R.string.blocked_keywords_preview_title)
            .setView(content)
            .setPositiveButton(R.string.close, null)
            .show()
    }
}
