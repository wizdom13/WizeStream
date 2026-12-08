/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.youtube.extractors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeStoryboardParserTest {
    private val template = "https://i.ytimg.com/sb/abcdefghijk/storyboard3_L\$L/\$N.jpg?sqp=token"
    private val low = "48#27#10#5#2#1000#M\$M#low"
    private val high = "160#90#21#5#2#2000#M\$M#high"

    @Test
    fun skipsMalformedQualityWithoutRenumberingValidSiblings() {
        val frames = YoutubeStoryboardParser.select("$template|$low|invalid#27#10#5#2#1000#bad#sig|$high", null)

        assertEquals(listOf(48, 160), frames.map { it.frameWidth })
        assertEquals(3, frames[1].urls.size)
        assertEquals("https://i.ytimg.com/sb/abcdefghijk/storyboard3_L2/M2.jpg?sqp=token&sigh=high", frames[1].urls.last())
        assertEquals(2, frames[1].getFrameBoundsAt(40_000)[0])
    }

    @Test
    fun fallsBackToAlreadyFetchedWebMetadataWhenPreferredHasNoUsableQuality() {
        val web = "$template|$high"
        assertEquals(160, YoutubeStoryboardParser.select("$template|bad", web).single().frameWidth)
        assertEquals(48, YoutubeStoryboardParser.select("$template|$low", web).single().frameWidth)
        assertTrue(YoutubeStoryboardParser.select("$template|bad", "$template|bad").isEmpty())
    }

    @Test
    fun rejectsZeroNegativeOverflowingAndExcessiveLayoutsWithoutLosingGoodLevels() {
        val invalid = listOf(
            "48#27#10#0#2#1000#M\$M#sig",
            "48#27#10#5#2#-1#M\$M#sig",
            "2147483647#27#10#2147483647#2#1000#M\$M#sig",
            "48#27#2147483646#1#1#1000#M\$M#sig"
        )
        val frames = YoutubeStoryboardParser.parse((listOf(template) + invalid + low).joinToString("|"))

        assertEquals(1, frames.size)
        assertEquals(48, frames.single().frameWidth)
        assertTrue(YoutubeStoryboardParser.parse("x".repeat(65_537)).isEmpty())
    }

    @Test
    fun retainsOnlyBoundedNonemptyWebMetadata() {
        val spec = "$template|$high"
        assertEquals(spec, YoutubeStoryboardParser.retainableSpec(spec))
        assertEquals(null, YoutubeStoryboardParser.retainableSpec("  "))
        assertEquals(null, YoutubeStoryboardParser.retainableSpec("x".repeat(65_537)))
    }

    @Test
    fun retainsSinglePageTemplatesAndBuildsAQueryWhenNeeded() {
        val frames = YoutubeStoryboardParser.parse("https://i.ytimg.com/sb/abcdefghijk/\$N.jpg|48#27#10#5#2#1000#default#sig")
        assertEquals(listOf("https://i.ytimg.com/sb/abcdefghijk/default.jpg?sigh=sig"), frames.single().urls)
    }
}
