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
    fun previewCanExplainSavedRulesEvenWhenBlockingIsDisabled() {
        val rules = ContentBlockingHelper.Rules.create(false, emptySet(), emptySet(), "spoiler")
        val item = StreamInfoItem(0, "https://example.test/video", "Spoiler warning", StreamType.VIDEO_STREAM)
        assertEquals("spoiler", rules.firstTitleKeyword(item.name))
        assertFalse(rules.isBlocked(item))
    }
}
