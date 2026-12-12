/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.learning.LearningPlaylistContext
import org.schabi.newpipe.player.playqueue.PlaylistPlayQueue

class LearningQueueStartSelectionTest {
    @Test
    fun firstWindowCannotReplaceTheChosenLessonBeforeReady() {
        val queue = course(1)
        val selected = queue.item!!
        val first = queue.getItem(0)!!
        queue.setRecovery(1, 42_000L)
        val start = LearningQueueStartSelection()
        start.begin(queue)

        assertFalse(start.acceptsIndex(queue, 0))
        assertFalse(start.acceptsEngine(queue, 0, null, false) { it === first })
        assertFalse(start.acceptsEngine(queue, 1, null, false) { it === selected })
        assertFalse(start.acceptsEngine(queue, 1, selected, false) { false })
        assertTrue(start.acceptsEngine(queue, 1, selected, false) { it === selected })
        assertFalse(start.acceptsIndex(queue, 0))
        assertTrue(start.acceptsEngine(queue, 1, selected, true) { it === selected })
        assertEquals("selected engine ready", start.lastRetirement)
        assertSame(selected, queue.item)
        assertEquals(42_000L, selected.recoveryPosition)
        assertTrue(start.acceptsIndex(queue, 0))
        assertTrue(start.acceptsIndex(queue, 2))
    }

    @Test
    fun explicitQueueSelectionAndNewSourceOwnerCanRetireStartup() {
        val start = LearningQueueStartSelection()
        val queue = course(1)
        start.begin(queue)
        queue.index = 2
        assertFalse(start.acceptsIndex(queue, 1))
        assertTrue(start.acceptsIndex(queue, 2))
        assertTrue(start.acceptsEngine(queue, 2, queue.item, true) { it === queue.item })

        start.begin(queue)
        val replacement = course(0)
        assertTrue(start.acceptsEngine(replacement, 0, replacement.item, true) { error("No pending selection") })
        assertEquals("queue replaced", start.lastRetirement)
        assertTrue(start.acceptsIndex(queue, 1))
        start.begin(queue)
        assertEquals(null, start.lastRetirement)
        start.clear("explicit stop")
        start.clear()
        assertEquals("explicit stop", start.lastRetirement)
        assertTrue(start.acceptsIndex(queue, 0))
    }

    @Test
    fun idlePreparationRequiresTheExactPendingLessonAndCanBeTakenOnlyOnce() {
        val start = LearningQueueStartSelection()
        val queue = course(1)
        val selected = queue.item!!
        val replacement = course(1)
        start.begin(queue)
        assertFalse(start.takeIdlePreparation(queue, 1, selected, true) { true })
        start.armIdlePreparation(queue)

        assertFalse(start.takeIdlePreparation(replacement, 1, selected, true) { true })
        assertFalse(start.takeIdlePreparation(queue, 0, selected, true) { true })
        assertFalse(start.takeIdlePreparation(queue, 1, queue.getItem(0), true) { true })
        assertFalse(start.takeIdlePreparation(queue, 1, selected, false) { true })
        assertFalse(start.takeIdlePreparation(queue, 1, selected, true) { false })
        assertTrue(start.takeIdlePreparation(queue, 1, selected, true) { it === selected })
        assertFalse(start.takeIdlePreparation(queue, 1, selected, true) { true })
    }

    @Test
    fun readinessErrorOrExplicitStopRetiresTheIdlePreparation() {
        val start = LearningQueueStartSelection()
        val queue = course(1)
        val selected = queue.item!!
        start.begin(queue)
        start.armIdlePreparation(queue)
        start.cancelIdlePreparation()
        assertFalse(start.takeIdlePreparation(queue, 1, selected, true) { true })

        start.begin(queue)
        start.armIdlePreparation(queue)
        start.clear()
        assertFalse(start.takeIdlePreparation(queue, 1, selected, true) { true })

        start.begin(queue)
        start.armIdlePreparation(queue)
        assertTrue(start.acceptsEngine(queue, 1, selected, true) { true })
        assertFalse(start.takeIdlePreparation(queue, 1, selected, true) { true })
    }

    @Test
    fun normalQueuesRetainExistingBehaviorAndCourseReuseRequiresAnAlignedEngine() {
        val start = LearningQueueStartSelection()
        val queue = course(1)
        val ordinary = course(1).apply { learningPlaylistContext = null }
        start.begin(ordinary)
        assertTrue(start.acceptsIndex(ordinary, 0))

        val requested = course(1)
        assertTrue(LearningQueueStartSelection.canReuse(requested, queue, queue.item, 1))
        assertFalse(LearningQueueStartSelection.canReuse(requested, queue, queue.getItem(0), 0))
        assertFalse(LearningQueueStartSelection.canReuse(requested, queue, queue.item, 0))
        requested.setRecovery(1, 0L)
        assertFalse(LearningQueueStartSelection.canReuse(requested, queue, queue.item, 1))
        assertTrue(LearningQueueStartSelection.canReuse(ordinary, queue, null, 0))
    }

    private fun course(index: Int) = PlaylistPlayQueue(
        0,
        "course",
        null,
        (1..3).map { StreamInfoItem(0, "lesson-$it", "Lesson $it", StreamType.VIDEO_STREAM) },
        index
    ).apply {
        learningPlaylistContext = LearningPlaylistContext("course", "Course", "study")
    }
}
