package org.schabi.newpipe.player.autoplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoplayFailureBudgetTest {
    @Test
    fun failuresAreBoundedAndNeverRevisitTheSameFailedItem() {
        val budget = AutoplayFailureBudget()
        assertTrue(budget.record(0, "first"))
        assertFalse(budget.record(0, "first"))
        assertTrue(budget.record(0, "second"))
        assertTrue(budget.record(0, "third"))
        assertFalse(budget.record(0, "fourth"))
        budget.markProgress()
        assertFalse(budget.record(0, "first"))
        assertTrue(budget.record(0, "fourth"))
        budget.reset()
        assertTrue(budget.record(0, "first"))
    }
}
