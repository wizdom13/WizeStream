/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

/** The established literal rule is a case-insensitive substring after caller normalization. */
internal object LiteralKeywordMatcher {
    @JvmStatic
    fun first(normalized: String, keywords: List<String>): String? {
        return keywords.firstOrNull { it.isNotEmpty() && normalized.contains(it) }
    }
}
