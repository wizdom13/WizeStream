/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterOverlayTargetsTest {
    private val starts = longArrayOf(0, 12_500, 30_250)

    @Test
    fun previousRestartsTheCurrentChapterAfterFiveSecondsOtherwiseReturnsToEarlierChapter() {
        assertEquals(ChapterOverlayTargets(null, 12_500), ChapterOverlayTargets.at(starts, 0))
        assertEquals(ChapterOverlayTargets(0, 30_250), ChapterOverlayTargets.at(starts, 12_500))
        assertEquals(ChapterOverlayTargets(0, 30_250), ChapterOverlayTargets.at(starts, 17_499))
        assertEquals(ChapterOverlayTargets(12_500, 30_250), ChapterOverlayTargets.at(starts, 17_500))
        assertEquals(ChapterOverlayTargets(12_500, null), ChapterOverlayTargets.at(starts, 30_250))
        assertEquals(ChapterOverlayTargets(30_250, null), ChapterOverlayTargets.at(starts, 36_000))
    }

    @Test
    fun aNonzeroFirstChapterAndEmptyChapterListHaveSafeBoundaries() {
        assertEquals(ChapterOverlayTargets(null, 1_250), ChapterOverlayTargets.at(longArrayOf(1_250, 2_500), 500))
        assertEquals(ChapterOverlayTargets(1_250, 2_500), ChapterOverlayTargets.at(longArrayOf(1_250, 2_500), 1_500))
        assertEquals(ChapterOverlayTargets(null, null), ChapterOverlayTargets.at(longArrayOf(), 1_500))
    }
}
