/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.plugin.KioskFilterGroup
import org.schabi.newpipe.extractor.plugin.KioskFilterKind
import org.schabi.newpipe.extractor.plugin.KioskFilterOption
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class KioskFilterDraftTest {
    @Test
    fun singleSelectionReplacesThePriorValueAndDoesNotMutateInitialChoice() {
        val initial = mapOf("sort" to listOf("recent"))
        val draft = KioskFilterDraft(initial)
        val group = KioskFilterGroup("sort", "Sort", KioskFilterKind.SORT, 1, false, listOf(KioskFilterOption("recent", "Recent"), KioskFilterOption("popular", "Popular")))
        assertTrue(draft.toggle(group, "popular"))
        assertEquals(mapOf("sort" to listOf("popular")), draft.snapshot())
        assertEquals(mapOf("sort" to listOf("recent")), initial)
        assertTrue(draft.toggle(group, "popular"))
        assertTrue(draft.snapshot().isEmpty())
    }

    @Test
    fun pagedChoicesRetainSelectedIdsAndRejectSelectionsOverTheLimit() {
        val draft = KioskFilterDraft(emptyMap())
        val group = KioskFilterGroup("tag", "Topic", KioskFilterKind.TAG, 2, true, emptyList())
        assertTrue(draft.toggle(group, "music"))
        assertTrue(draft.toggle(group, "science"))
        assertFalse(draft.toggle(group, "nature"))
        val applied = draft.snapshot()
        draft.clear("tag")
        assertTrue(draft.snapshot().isEmpty())
        assertEquals(mapOf("tag" to listOf("music", "science")), applied)
        draft.clearAll()
    }

    @Test
    fun rememberingRequiresExplicitConsentAndAnAuthorizedScope() {
        val selected = mapOf("sort" to listOf("popular"))
        val draft = KioskFilterDraft(selected)
        assertEquals(KioskRememberAction.NONE, draft.rememberAction(true))
        draft.remember = true
        assertEquals(KioskRememberAction.SAVE, draft.rememberAction(true))
        assertEquals(KioskRememberAction.NONE, draft.rememberAction(false))
        assertEquals(selected, draft.snapshot())
    }

    @Test
    fun uncheckOrResetForgetsOnlyAnExistingRememberedSelection() {
        val draft = KioskFilterDraft(mapOf("sort" to listOf("popular")), true)
        assertEquals(KioskRememberAction.SAVE, draft.rememberAction(true))
        draft.remember = false
        assertEquals(KioskRememberAction.FORGET, draft.rememberAction(true))
        assertEquals(KioskRememberAction.NONE, draft.rememberAction(false))
        draft.remember = true
        draft.clearAll()
        assertEquals(KioskRememberAction.FORGET, draft.rememberAction(true))
    }

    @Test
    fun providerRankingKeepsItsOrderWhileLocalExclusionsStillApply() {
        val items = listOf(
            StreamInfoItem(0, "https://example.invalid/one", "First", StreamType.VIDEO_STREAM),
            StreamInfoItem(0, "https://example.invalid/two", "Music", StreamType.VIDEO_STREAM),
            StreamInfoItem(0, "https://example.invalid/three", "Hidden", StreamType.VIDEO_STREAM)
        )
        val rules = DiscoveryRules(interests = listOf("music"), hidden = listOf("hidden"))
        assertEquals(listOf(items[1], items[0]), rules.apply(items, emptySet()))
        assertEquals(listOf(items[0], items[1]), rules.apply(items, emptySet(), preserveProviderOrder = true))
    }
}
