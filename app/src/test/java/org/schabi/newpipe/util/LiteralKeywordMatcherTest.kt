/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class LiteralKeywordMatcherTest {
    @Test
    fun formattingOnlyRulesCannotHideUnrelatedTitles() {
        val pasted = "\uFEFF,\u200f\u061C,\u200B, \u2067 \u2069 ,spoiler"
        val rules = ContentBlockingHelper.Rules.create(true, emptySet(), emptySet(), pasted)
        assertEquals("spoiler", ContentBlockingHelper.sanitizeKeywords(pasted))
        assertNull(rules.firstTitleKeyword("\u200fNews\u200B today"))
        assertEquals("spoiler", rules.firstTitleKeyword("Spoiler warning"))
    }

    @Test
    fun embeddedJoinersAndLiteralPunctuationRemainIntact() {
        val keyword = "👩\u200D💻"
        assertEquals("$keyword\n#\nفارسی", ContentBlockingHelper.sanitizeKeywords("$keyword,#,فارسی"))
    }

    @Test
    fun previewAndActualLiteralBlockingUseIdenticalSubstringRules() {
        val rules = ContentBlockingHelper.Rules.create(true, emptySet(), emptySet(), "  KI , spoiler\n")
        val item = StreamInfoItem(0, "https://example.test/video", "Ski lesson", StreamType.VIDEO_STREAM)
        assertEquals("ki", rules.firstTitleKeyword(item.name))
        assertTrue(rules.isBlocked(item))

        val unrelated = StreamInfoItem(0, "https://example.test/other", "Garden tour", StreamType.VIDEO_STREAM).apply {
            uploaderName = "Ski channel"
        }
        assertNull(rules.firstTitleKeyword(unrelated.name))
        assertNull(rules.firstUploaderKeyword(unrelated.uploaderName))
        assertFalse(rules.isBlocked(unrelated))
    }

    @Test
    fun uploaderPreviewRespectsExistingOptInAndDoesNotInventEmptyRules() {
        val rules = ContentBlockingHelper.Rules.create(true, emptySet(), emptySet(), " KI,\n,ki ", true, emptySet())
        assertEquals("ki", rules.firstUploaderKeyword("SKI channel"))
        assertNull(rules.firstTitleKeyword("Garden tour"))
        assertNull(rules.firstTitleKeyword(null))
        assertNull(LiteralKeywordMatcher.first("anything", listOf("")))
    }

    @Test
    fun wholeWordModeAvoidsPartialMatchesButKeepsLaterExactOccurrences() {
        assertNull(LiteralKeywordMatcher.first("ski lesson", listOf("ki"), true))
        assertEquals("ki", LiteralKeywordMatcher.first("ski and ki!", listOf("ki"), true))
        assertEquals("spoiler", LiteralKeywordMatcher.first("spoiler-warning", listOf("spoiler"), true))
        assertNull(LiteralKeywordMatcher.first("ski_ki2", listOf("ki"), true))
        assertEquals("world news", LiteralKeywordMatcher.first("today: world news.", listOf("world news"), true))
    }

    @Test
    fun unicodeLettersAndCombiningMarksAreNotArtificialWordBoundaries() {
        assertNull(LiteralKeywordMatcher.first("éditions", listOf("édition"), true))
        assertNull(LiteralKeywordMatcher.first("cafe\u0301", listOf("cafe"), true))
        assertNull(LiteralKeywordMatcher.first("𐐨news", listOf("news"), true))
        assertEquals("news", LiteralKeywordMatcher.first("𐐨 news", listOf("news"), true))
        assertEquals("خبر", LiteralKeywordMatcher.first("خبر عاجل", listOf("خبر"), true))
        assertNull(LiteralKeywordMatcher.first("أخبار", listOf("بار"), true))
        assertEquals("ki", LiteralKeywordMatcher.first("ski lesson", listOf("ki")))
    }

    @Test
    fun previewCanExplainSavedRulesEvenWhenBlockingIsDisabled() {
        val rules = ContentBlockingHelper.Rules.create(false, emptySet(), emptySet(), "spoiler")
        val item = StreamInfoItem(0, "https://example.test/video", "Spoiler warning", StreamType.VIDEO_STREAM)
        assertEquals("spoiler", rules.firstTitleKeyword(item.name))
        assertFalse(rules.isBlocked(item))
    }
}
