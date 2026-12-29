// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.util

import android.content.Context
import android.text.format.DateFormat
import androidx.preference.PreferenceManager
import java.time.OffsetDateTime
import java.util.Date
import org.schabi.newpipe.extractor.localization.DateWrapper

object VideoCardDate {
    @JvmStatic
    fun display(context: Context, date: DateWrapper?, original: String?): String? = absolute(context, date?.offsetDateTime(), date?.isApproximation != false)
        ?: Localization.relativeTimeOrTextual(context, date, original)

    fun absolute(context: Context, date: OffsetDateTime?, approximate: Boolean): String? {
        if (date == null || approximate || !PreferenceManager.getDefaultSharedPreferences(context).getBoolean("absolute_video_dates", false)) return null
        return DateFormat.getDateFormat(context).format(Date(date.toInstant().toEpochMilli()))
    }
}
