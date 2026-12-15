/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import io.reactivex.rxjava3.disposables.Disposable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RealtimeTranslationSessionTest {
    private class Harness {
        data class Read(val text: String, val callback: (String?) -> Unit, val disposable: Disposable)
        data class Timeout(val delay: Long, val task: Runnable, val disposable: Disposable)

        var time = 0L
        var target: String? = "en"
        var changes = 0
        val reads = mutableListOf<Read>()
        val timeouts = mutableListOf<Timeout>()
        val session = RealtimeTranslationSession(
            { text, callback ->
                Disposable.empty().also { reads += Read(text, callback, it) }
            },
            { time },
            { delay, task -> Disposable.empty().also { timeouts += Timeout(delay, task, it) } },
            { target },
            { changes++ }
        )

        fun offer(text: String, deadline: Long = time + 10_000) = session.offer(text, deadline)

        fun finish(text: String?) = reads.last().callback(text)
    }

    @Test
    fun burstKeepsOnlyLatestPendingTextsAndNeverStartsParallelRequests() {
        val h = Harness()
        h.offer("first")
        repeat(10_000) { h.offer("message $it") }
        assertEquals(1, h.reads.size)
        assertEquals(RealtimeTranslationSession.MAX_PENDING, h.session.pendingCount)
        assertTrue(h.session.hasActiveRequest)
        h.finish("translated")
        assertEquals("translated", h.session.displayText("first"))
        assertEquals("message 9999", h.reads.last().text)
        assertEquals(2, h.reads.size)
        assertEquals(1, h.changes)
    }

    @Test
    fun duplicateAndCacheHitsDoNotScheduleRepeatedBackendRequests() {
        val h = Harness()
        repeat(100) { h.offer("same") }
        assertEquals(1, h.reads.size)
        assertEquals(0, h.session.pendingCount)
        h.finish("result")
        repeat(100) {
            h.offer("same")
            assertEquals("result", h.session.displayText("same"))
        }
        assertEquals(1, h.reads.size)
        h.offer("unsupported")
        h.finish(null)
        h.offer("unsupported")
        assertEquals("unsupported", h.session.displayText("unsupported"))
        assertEquals(2, h.reads.size)
    }

    @Test
    fun failedTranslationCanRetryAfterCooldownWithoutEvictingSuccessfulTranslations() {
        val h = Harness()
        h.offer("translated source")
        h.finish("result")
        h.offer("temporary failure")
        h.finish(null)

        h.time = RealtimeTranslationSession.FAILURE_CACHE_MS - 1
        repeat(100) { h.offer("temporary failure") }
        assertEquals(2, h.reads.size)
        assertEquals("temporary failure", h.session.displayText("temporary failure"))

        h.time++
        h.offer("translated source")
        assertEquals("result", h.session.displayText("translated source"))
        h.offer("temporary failure")
        assertEquals(3, h.reads.size)
        h.finish("recovered")
        assertEquals("recovered", h.session.displayText("temporary failure"))
    }

    @Test
    fun cacheIsBoundedAndEvictsOldEntries() {
        val h = Harness()
        repeat(1000) { index ->
            h.offer("source $index")
            h.finish("result $index")
            assertTrue(h.session.cacheCount <= RealtimeTranslationSession.MAX_CACHE)
        }
        assertEquals(RealtimeTranslationSession.MAX_CACHE, h.session.cacheCount)
        assertEquals("source 0", h.session.displayText("source 0"))
        assertEquals("result 999", h.session.displayText("source 999"))
    }

    @Test
    fun expiredResultsAndPendingTextsCannotUpdateTheSurface() {
        val h = Harness()
        h.offer("old", 10)
        h.offer("also old", 10)
        h.time = 11
        h.finish("late")
        assertEquals(0, h.changes)
        assertEquals("old", h.session.displayText("old"))
        assertEquals(1, h.reads.size)
        assertFalse(h.session.hasActiveRequest)
        assertEquals(0, h.session.pendingCount)
    }

    @Test
    fun timeoutRetiresTheRequestAndLateCompletionCannotReplaceNewContent() {
        val h = Harness()
        h.offer("stuck")
        val old = h.reads.last()
        h.offer("next")
        h.timeouts.last().task.run()
        assertTrue(old.disposable.isDisposed())
        assertEquals("next", h.reads.last().text)
        old.callback("late")
        assertEquals("stuck", h.session.displayText("stuck"))
        h.finish("current")
        assertEquals("current", h.session.displayText("next"))
        assertEquals(1, h.changes)
    }

    @Test
    fun privateIntervalDiscardsQueuedTextAndNeverStartsAutomaticWork() {
        val h = Harness()
        h.offer("before")
        h.offer("pending")
        h.target = null
        h.finish("late")
        h.offer("private")
        assertEquals("private", h.session.displayText("private"))
        assertEquals(1, h.reads.size)
        assertEquals(0, h.session.pendingCount)
        assertEquals(0, h.changes)
        h.target = "2:main:en"
        h.offer("after")
        assertEquals(listOf("before", "after"), h.reads.map { it.text })
        h.finish("translated")
        assertEquals("translated", h.session.displayText("after"))
    }

    @Test
    fun aNewSessionWithTheSameLanguageCannotReuseCachedText() {
        val h = Harness()
        h.target = "0:main:en"
        h.offer("caption")
        h.finish("old")
        h.target = "4:main:en"
        assertEquals("caption", h.session.displayText("caption"))
        h.offer("caption")
        h.target = "4:other:en"
        h.finish("wrong profile")
        assertEquals("caption", h.session.displayText("caption"))
        assertEquals(1, h.changes)
    }

    @Test
    fun resetTargetChangeAndCloseClearOwnedStateAndIgnoreOldCallbacks() {
        val h = Harness()
        h.offer("cached")
        h.finish("translation")
        h.offer("running")
        h.offer("queued")
        val old = h.reads.last()
        h.target = "fr"
        assertEquals("cached", h.session.displayText("cached"))
        assertTrue(old.disposable.isDisposed())
        old.callback("stale")
        assertEquals(0, h.session.pendingCount)
        assertEquals(0, h.session.cacheCount)
        h.offer("new source")
        h.session.reset()
        h.finish("retired")
        assertEquals(1, h.changes)
        h.session.close()
        h.offer("after close")
        assertEquals(3, h.reads.size)
        assertFalse(h.session.hasActiveRequest)
    }

    @Test
    fun oversizedAndBlankInputsAndOutputsFallBackToOriginal() {
        val h = Harness()
        h.offer(" ")
        h.offer("x".repeat(RealtimeTranslationSession.MAX_INPUT + 1))
        assertTrue(h.reads.isEmpty())
        h.offer("valid")
        h.finish("x".repeat(RealtimeTranslationSession.MAX_OUTPUT + 1))
        assertEquals("valid", h.session.displayText("valid"))
        assertEquals(0, h.changes)
    }

    @Test
    fun expiredActiveRequestDoesNotDelayNewVisibleText() {
        val h = Harness()
        h.offer("expired", 10)
        val old = h.reads.single()
        val timeout = h.timeouts.single()
        h.time = 11
        h.offer("visible", 100)
        assertTrue(old.disposable.isDisposed())
        assertTrue(timeout.disposable.isDisposed())
        assertEquals("visible", h.reads.last().text)
        assertEquals(2, h.reads.size)
        old.callback("stale")
        timeout.task.run()
        assertEquals("expired", h.session.displayText("expired"))
        h.finish("fresh")
        assertEquals("fresh", h.session.displayText("visible"))
        assertEquals(1, h.changes)
    }

    @Test
    fun delayedBackendTimeoutHonorsCooldownAndStartsPendingWork() {
        val h = Harness()
        h.offer("stuck", 100_000)
        val old = h.reads.single()
        val timeout = h.timeouts.single()
        h.offer("next", 100_000)
        h.time = RealtimeTranslationSession.MAX_REQUEST_MS + 1

        h.offer("stuck", 100_000)
        assertTrue(old.disposable.isDisposed())
        assertTrue(timeout.disposable.isDisposed())
        assertEquals(2, h.reads.size)
        assertEquals("next", h.reads.last().text)
        repeat(100) { h.offer("stuck", 100_000) }
        old.callback("late")
        timeout.task.run()
        assertEquals("stuck", h.session.displayText("stuck"))
        assertEquals(0, h.session.pendingCount)
        h.finish("translated next")
        assertEquals(2, h.reads.size)
        assertEquals("translated next", h.session.displayText("next"))

        h.time += RealtimeTranslationSession.FAILURE_CACHE_MS
        h.offer("stuck", 100_000)
        assertEquals(3, h.reads.size)
        assertEquals("stuck", h.reads.last().text)
    }

    @Test
    fun retainVisibleTextsCancelsOldWorkWithoutClearingSharedCache() {
        val h = Harness()
        h.offer("cached")
        h.finish("translation")
        h.offer("obsolete")
        val old = h.reads.last()
        h.offer("also obsolete")
        h.offer("visible")
        h.session.retainPendingTexts(setOf("visible"))
        assertTrue(old.disposable.isDisposed())
        assertEquals("visible", h.reads.last().text)
        assertEquals(0, h.session.pendingCount)
        old.callback("stale")
        assertEquals("obsolete", h.session.displayText("obsolete"))
        assertEquals("translation", h.session.displayText("cached"))
    }

    @Test
    fun expiredCueReleasesTheSlotForAlreadyPendingWork() {
        val h = Harness()
        h.offer("short cue", 100)
        val old = h.reads.single()
        h.offer("next cue", 500)
        assertEquals(100L, h.timeouts.single().delay)
        h.time = 100
        h.timeouts.single().task.run()
        assertTrue(old.disposable.isDisposed())
        assertEquals("next cue", h.reads.last().text)
        assertEquals(400L, h.timeouts.last().delay)
        old.callback("obsolete")
        assertEquals("short cue", h.session.displayText("short cue"))
        h.finish("next translation")
        assertEquals("next translation", h.session.displayText("next cue"))
    }

    @Test
    fun duplicateActiveOfferExtendsUsefulDeadlineButNotBackendBudget() {
        val h = Harness()
        h.offer("shared", 100)
        val originalTimeout = h.timeouts.single()
        h.time = 50
        h.offer("shared", 300)
        assertTrue(originalTimeout.disposable.isDisposed())
        assertEquals(250L, h.timeouts.last().delay)
        originalTimeout.task.run()
        assertTrue(h.session.hasActiveRequest)
        assertEquals(1, h.reads.size)

        h.time = 60
        h.offer("shared", 10_000)
        assertEquals(RealtimeTranslationSession.MAX_REQUEST_MS - 60L, h.timeouts.last().delay)
        h.time = RealtimeTranslationSession.MAX_REQUEST_MS
        h.finish("too late")
        assertEquals("shared", h.session.displayText("shared"))
        assertEquals(0, h.changes)
        assertFalse(h.session.hasActiveRequest)
    }

    @Test
    fun duplicatePendingOffersKeepTheLongestUsefulDeadline() {
        val h = Harness()
        h.offer("active")
        h.offer("shared", 100)
        h.offer("shared", 20)
        h.time = 30
        h.finish("active translated")
        assertEquals("shared", h.reads.last().text)
        h.finish("shared translated")
        assertEquals("shared translated", h.session.displayText("shared"))
    }
}
