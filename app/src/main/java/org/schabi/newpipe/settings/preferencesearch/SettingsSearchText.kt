/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.preferencesearch

import java.text.Normalizer
import java.util.Locale

/** Fold localized display formatting only for matching. Never rewrite stored preference values. */
internal object SettingsSearchText {
    private val marks = Regex("[\\p{M}\\u0640\\u200e\\u200f\\u061c\\u2066-\\u2069]+")
    private val spacing = Regex("[\\p{Z}\\s\\u200b]+")

    @JvmStatic
    fun normalize(text: String): String {
        val folded = Normalizer.normalize(text, Normalizer.Form.NFKD)
        return spacing.replace(marks.replace(folded, "").lowercase(Locale.ROOT), " ").trim()
    }
}
