// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.local.actions

import android.app.Application
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RecentUndoClockTest {
    @Test
    fun groupWatchAndIndividualActionsShareOneExpiryClock() {
        val undone = mutableListOf<String>()
        val single = RecentUndoActions.record("one", "Quick add") { undone.add("single") }
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        val batch = RecentUndoActions.recordBatch("one", "Mark group watched", 3) { undone.add("group") }

        assertEquals(listOf(batch, single), RecentUndoActions.snapshot("one").map { it.id })
        assertNull(RecentUndoActions.claim(batch, "two"))
        for (id in listOf(batch, single)) {
            val action = requireNotNull(RecentUndoActions.claim(id, "one"))
            assertTrue(executeRecentUndo("one", { "one" }, action))
            RecentUndoActions.finish(id, true)
        }
        assertEquals(listOf("group", "single"), undone)
        assertTrue(RecentUndoActions.snapshot("one").isEmpty())

        val expiring = RecentUndoActions.recordBatch("one", "Group", 2) { true }
        ShadowSystemClock.advanceBy(Duration.ofMinutes(5))
        assertEquals(expiring, RecentUndoActions.snapshot("one").single().id)
        ShadowSystemClock.advanceBy(Duration.ofMillis(1))
        assertNull(RecentUndoActions.claim(expiring, "one"))
    }
}
