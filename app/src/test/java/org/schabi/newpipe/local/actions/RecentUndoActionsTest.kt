package org.schabi.newpipe.local.actions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentUndoActionsTest {
    @Test
    fun displayedSnapshotContainsOnlyLabelsAndCannotKeepAnExpiredUndoAvailable() {
        val store = UndoHistory(capacity = 1, maxAgeMillis = 100)
        val id = store.record("one", "Playlist", { true }, now = 1000)
        val displayed = store.snapshot("one", 1001)
        assertEquals(listOf(UndoHistory.Summary(id, "Playlist")), displayed)
        assertTrue(store.snapshot("one", 1101).isEmpty())
        assertNull(store.claim(displayed.single().id, "one", 1101))
    }

    @Test
    fun journalIsProfileScopedBoundedAndExpires() {
        val store = UndoHistory(capacity = 2, maxAgeMillis = 100)
        val first = store.record("one", "A", { true }, now = 1000)
        store.record("two", "B", { true }, now = 1001)
        store.record("one", "C", { true }, now = 1002)
        assertNull(store.claim(first, "one", 1003))
        assertEquals(1, store.snapshot("two", 1003).size)
        assertEquals(1, store.snapshot("one", 1003).size)
        assertTrue(store.snapshot("one", 1200).isEmpty())
    }

    @Test
    fun largeActionsShareOneBoundedRetentionBudget() {
        val store = UndoHistory(capacity = 20, maxWeight = 5)
        val first = store.record("one", "First batch", { true }, now = 100, weight = 3)
        val next = store.record("two", "Second batch", { true }, now = 101, weight = 4)
        assertNull(store.claim(first, "one", 102))
        assertEquals(next, store.snapshot("two", 102).single().id)
    }

    @Test
    fun queuedUndoDoesNotExecuteAfterProfileSwitch() {
        val store = UndoHistory()
        var calls = 0
        val id = store.record("one", "Playlist", {
            calls++
            true
        }, now = 1)
        val operation = requireNotNull(store.claim(id, "one", 2))

        val success = executeRecentUndo("one", { "two" }, operation)
        store.finish(id, success)

        assertFalse(success)
        assertEquals(0, calls)
        assertNull(store.claim(id, "two", 3))
        val retry = requireNotNull(store.claim(id, "one", 3))
        assertTrue(executeRecentUndo("one", { "one" }, retry))
        assertEquals(1, calls)
        store.finish(id, true)
        assertTrue(store.snapshot("one", 4).isEmpty())
    }

    @Test
    fun claimPreventsDoubleUndoAndFailedUndoRemainsAvailable() {
        val store = UndoHistory()
        val id = store.record("one", "Playlist", { true }, now = 1)
        assertNull(store.claim(id, "two", 2))
        val operation = store.claim(id, "one", 2)
        assertTrue(operation != null)
        assertNull(store.claim(id, "one", 2))
        store.finish(id, false)
        assertFalse(store.snapshot("one", 3).isEmpty())
        store.claim(id, "one", 3)
        store.finish(id, true)
        assertTrue(store.snapshot("one", 4).isEmpty())
    }
}
