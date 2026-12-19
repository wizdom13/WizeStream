package org.schabi.newpipe.fragments.detail

import android.widget.TextView
import androidx.core.view.isVisible
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.util.Localization

internal object DescriptionDate {
    @JvmStatic
    fun bind(view: TextView, info: StreamInfo?) {
        val structured = info?.uploadDate?.offsetDateTime()
        val date = choose(structured?.let { Localization.formatDate(it) }, info?.textualUploadDate)
        val type = info?.streamType
        val label = when {
            info?.isUpcoming == true -> R.string.description_scheduled_date
            type == StreamType.LIVE_STREAM || type == StreamType.AUDIO_LIVE_STREAM -> R.string.description_live_date
            type == StreamType.POST_LIVE_STREAM || type == StreamType.POST_LIVE_AUDIO_STREAM -> R.string.description_broadcast_date
            structured != null -> R.string.upload_date_text
            else -> null
        }
        view.text = if (date != null && label != null) view.context.getString(label, date) else date
        view.isVisible = date != null
    }

    internal fun choose(formatted: String?, provider: String?): String? = formatted ?: provider?.trim()?.takeIf {
        it.length in 1..128 && it.any(Char::isDigit) && it.none(Char::isISOControl)
    }
}
