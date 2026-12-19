/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.Context
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R

internal object CollectedTagPaging {
    const val MIN = 25
    const val MAX = 200

    fun read(context: Context): Int = PreferenceManager.getDefaultSharedPreferences(context)
        .getInt(context.getString(R.string.collected_tags_page_size_key), TagObservationDao.PAGE_SIZE)
        .coerceIn(MIN, MAX)
}
