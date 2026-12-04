/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import java.util.ArrayDeque
import java.util.concurrent.FutureTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.sponsorblock.SponsorBlockAction
import org.schabi.newpipe.extractor.sponsorblock.SponsorBlockCategory
import org.schabi.newpipe.extractor.sponsorblock.SponsorBlockSegment

class OfflineSponsorBlockRequestTest {
    private class Harness {
        val worker = ArrayDeque<FutureTask<Unit>>()
        val main = ArrayDeque<Runnable>()
        val reads = mutableListOf<String>()
        val cancellations = mutableListOf<String>()
        var failRead = false
        val results = mutableListOf<String>()
        var current = true
        val request = OfflineSponsorBlockRequest(
            { task -> FutureTask(task, Unit).also(worker::addLast) },
            { main.addLast(it) },
            { uri ->
                OfflineSponsorBlockRequest.ReadOperation(
                    {
                        reads += uri
                        check(!failRead)
                        listOf(SponsorBlockSegment(uri, 1000.0, 2000.0, SponsorBlockCategory.SPONSOR, SponsorBlockAction.SKIP, 0))
                    },
                    { cancellations += uri }
                )
            }
        )

        fun load(uri: String) {
            request.load(uri, { current }) { segments -> results += segments.map { it.uuid } }
        }
    }

    @Test
    fun providerReadIsDeferredAndResultIsDispatchedSeparately() {
        val h = Harness()
        h.load("first")
        assertTrue(h.reads.isEmpty())
        h.worker.removeFirst().run()
        assertEquals(listOf("first"), h.reads)
        assertTrue(h.results.isEmpty())
        h.main.removeFirst().run()
        assertEquals(listOf("first"), h.results)
    }

    @Test
    fun resultAlreadyPostedForOldItemCannotReplaceNewItem() {
        val h = Harness()
        h.load("first")
        h.worker.removeFirst().run()
        h.load("second")
        assertEquals(listOf("first"), h.cancellations)
        h.main.removeFirst().run()
        assertTrue(h.results.isEmpty())
        h.worker.removeFirst().run()
        h.main.removeFirst().run()
        assertEquals(listOf("second"), h.results)
    }

    @Test
    fun cancellationBeforeWorkerAndAfterPostingRejectsStaleWork() {
        val h = Harness()
        h.load("queued")
        h.request.cancel()
        h.worker.removeFirst().run()
        assertTrue(h.reads.isEmpty())
        h.load("posted")
        h.worker.removeFirst().run()
        h.request.cancel()
        h.main.removeFirst().run()
        assertTrue(h.results.isEmpty())
    }

    @Test
    fun failedReadDeliversEmptyResultAndDoesNotRetainTheOperation() {
        val h = Harness()
        h.failRead = true
        var delivered = false
        h.request.load("failed", { true }) { segments ->
            delivered = true
            assertTrue(segments.isEmpty())
        }
        h.worker.removeFirst().run()
        h.main.removeFirst().run()
        assertTrue(delivered)
        h.request.cancel()
        assertTrue(h.cancellations.isEmpty())
        h.failRead = false
        h.load("next")
        h.worker.removeFirst().run()
        h.main.removeFirst().run()
        assertEquals(listOf("next"), h.results)
    }

    @Test
    fun replacedEngineOrItemRejectsResultEvenWithoutExplicitCancellation() {
        val h = Harness()
        h.load("same-uri")
        h.worker.removeFirst().run()
        h.current = false
        h.main.removeFirst().run()
        assertTrue(h.results.isEmpty())
        h.current = true
        h.load("same-uri")
        h.worker.removeFirst().run()
        h.main.removeFirst().run()
        assertEquals(listOf("same-uri"), h.results)
    }
}
