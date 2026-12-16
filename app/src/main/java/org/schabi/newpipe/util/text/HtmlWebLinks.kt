/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.text

import android.text.SpannableStringBuilder
import android.text.style.URLSpan
import android.text.util.Linkify

/** HTML descriptions may contain a mixture of explicit anchors and bare URLs. */
internal object HtmlWebLinks {
    @JvmStatic
    fun addMissingWebLinks(text: CharSequence): SpannableStringBuilder {
        val result = SpannableStringBuilder(text)
        // Linkify removes existing URLSpans, so discover candidates on a separate plain copy.
        val detected = SpannableStringBuilder(text.toString())
        Linkify.addLinks(detected, Linkify.WEB_URLS)
        for (span in detected.getSpans(0, detected.length, URLSpan::class.java)) {
            val start = detected.getSpanStart(span)
            val end = detected.getSpanEnd(span)
            val hasAnchor = result.getSpans(start, end, URLSpan::class.java).any {
                result.getSpanStart(it) < end && result.getSpanEnd(it) > start
            }
            if (!hasAnchor) {
                result.setSpan(span, start, end, detected.getSpanFlags(span))
            }
        }
        return result
    }
}
