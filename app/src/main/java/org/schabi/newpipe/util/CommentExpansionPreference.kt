/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.content.Context
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.util.text.TextEllipsizer

/** Presentation only: expanding a comment never fetches its replies or more pages. */
object CommentExpansionPreference {
    @JvmStatic
    fun show(context: Context, serviceId: Int, ellipsizer: TextEllipsizer, description: Description) {
        val expand = serviceId == ServiceList.YouTube.serviceId &&
            PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(context.getString(R.string.comment_auto_expand_key), false)
        ellipsizer.setContent(description)
        if (expand) ellipsizer.expand() else ellipsizer.ellipsize()
    }
}
