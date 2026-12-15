/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

/** The default remains the established case-insensitive literal substring rule. */
internal object LiteralKeywordMatcher {
    /** Ignore pasted formatting-only rows without changing valid script or emoji sequences. */
    @JvmStatic
    fun hasKeywordContent(value: String): Boolean {
        var index = 0
        while (index < value.length) {
            val point = Character.codePointAt(value, index)
            if (!Character.isWhitespace(point) && !Character.isSpaceChar(point) &&
                !Character.isISOControl(point) && Character.getType(point) != Character.FORMAT.toInt()
            ) {
                return true
            }
            index += Character.charCount(point)
        }
        return false
    }

    @JvmStatic
    @JvmOverloads
    fun first(normalized: String, keywords: List<String>, wholeWords: Boolean = false): String? = keywords.firstOrNull { it.isNotEmpty() && matches(normalized, it, wholeWords) }

    private fun matches(text: String, keyword: String, wholeWords: Boolean): Boolean {
        if (!wholeWords) return text.contains(keyword)
        var start = text.indexOf(keyword)
        while (start >= 0) {
            val end = start + keyword.length
            if ((start == 0 || !wordCharacter(Character.codePointBefore(text, start))) &&
                (end == text.length || !wordCharacter(Character.codePointAt(text, end)))
            ) {
                return true
            }
            start = text.indexOf(keyword, start + 1)
        }
        return false
    }

    private fun wordCharacter(codePoint: Int): Boolean {
        if (Character.isLetterOrDigit(codePoint)) return true
        return when (Character.getType(codePoint)) {
            Character.NON_SPACING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
            Character.CONNECTOR_PUNCTUATION.toInt() -> true

            else -> false
        }
    }
}
