/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import java.util.ArrayDeque
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Keeps the worker or UI delivery blocked to exercise the retention window deterministically. */
class CommentTranslationSchedulerTest {
    private lateinit var worker: ThreadPoolExecutor
    private lateinit var scheduler: CommentTranslationScheduler
    private val delivery = QueuedDelivery()
    private val requests = mutableListOf<CommentTranslationRequest<Recipient>>()
    private val gates = mutableListOf<CountDownLatch>()

    @Before
    fun setUp() {
        worker = ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(MAX_PENDING),
            ThreadFactory { task -> Thread(task, "comment-translation-test").apply { isDaemon = true } },
            ThreadPoolExecutor.AbortPolicy()
        )
        scheduler = CommentTranslationScheduler(delivery, MAX_PENDING, worker)
    }

    @After
    fun tearDown() {
        requests.forEach { it.dispose() }
        gates.forEach { it.countDown() }
        worker.shutdownNow()
        assertTrue("Translation test worker did not stop", worker.awaitTermination(5, TimeUnit.SECONDS))
        delivery.clear()
    }

    @Test
    fun cancellingQueuedWorkRemovesItsTaskAndReleasesTheUiCallbackAndText() {
        val release = holdWorker()
        val recipient = Recipient()
        val started = AtomicInteger()
        val request = submit("Queued comment", recipient) { started.incrementAndGet() }
        assertEquals(1, worker.queue.size)

        request.dispose()

        assertTrue(request.isDisposed())
        assertEquals(0, worker.queue.size)
        assertReferencesReleased(request)
        release.countDown()
        awaitWorkerIdle()
        assertEquals(0, started.get())
        assertEquals(0, delivery.size)
        assertTrue(recipient.results.isEmpty())
    }

    @Test
    fun repeatedRetiredBindsDoNotAccumulateAndTheCurrentCommentStillCompletes() {
        val release = holdWorker()
        val old = Recipient()
        val started = CopyOnWriteArrayList<String>()
        repeat(200) { index ->
            val request = submit("Retired comment $index", old) {
                started += requireNotNull(it.text)
                it.deliver { callback -> callback.results += "stale" }
            }
            request.dispose()
            assertEquals("Retired bind $index must leave no queued task", 0, worker.queue.size)
            assertReferencesReleased(request)
        }
        val current = Recipient()
        val live = submit("Current comment", current) {
            started += requireNotNull(it.text)
            it.deliver { callback -> callback.results += "available" }
        }
        assertEquals(1, worker.queue.size)

        release.countDown()
        awaitWorkerIdle()
        delivery.runAll()

        assertEquals(listOf("Current comment"), started)
        assertTrue(old.results.isEmpty())
        assertEquals(listOf("available"), current.results)
        assertTrue(live.isDisposed())
        assertReferencesReleased(live)
    }

    @Test
    fun cancellationWhileWorkIsRunningRejectsItsLateResult() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1).also(gates::add)
        val finished = CountDownLatch(1)
        val recipient = Recipient()
        val request = submit("Running comment", recipient) {
            entered.countDown()
            try {
                // A platform call may finish despite cancellation or interruption.
                try {
                    release.await(5, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    // Still deliver its eventual result to exercise request ownership.
                }
                it.deliver { callback -> callback.results += "late" }
            } finally {
                finished.countDown()
            }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))

        request.dispose()
        assertReferencesReleased(request)
        release.countDown()

        assertTrue(finished.await(5, TimeUnit.SECONDS))
        awaitWorkerIdle()
        assertEquals(0, delivery.size)
        delivery.runAll()
        assertTrue(recipient.results.isEmpty())
    }

    @Test
    fun cancellationRemovesAResultAlreadyWaitingForTheMainThread() {
        val recipient = Recipient()
        val request = submit("Finished comment", recipient) {
            it.deliver { callback -> callback.results += "stale result" }
        }
        delivery.awaitSize(1)
        assertNull("Completed backend work must release its input before UI delivery", request.text)
        assertTrue(recipient.results.isEmpty())

        request.dispose()

        assertEquals(0, delivery.size)
        assertReferencesReleased(request)
        delivery.runAll()
        assertTrue(recipient.results.isEmpty())
    }

    @Test
    fun saturationStaysBoundedAndRejectsWithoutRunningBackendWorkOnTheCaller() {
        val release = holdWorker()
        val started = CopyOnWriteArrayList<String>()
        val finished = CountDownLatch(MAX_PENDING)
        val accepted = List(MAX_PENDING) { index ->
            Recipient().also { recipient ->
                submit("Accepted $index", recipient) {
                    started += Thread.currentThread().name
                    it.deliver { callback -> callback.results += "available" }
                    finished.countDown()
                }
            }
        }
        val rejected = Recipient()
        val rejectedRequest = submit("Overflow", rejected) {
            started += "Rejected work must not run"
        }

        assertEquals(MAX_PENDING, worker.queue.size)
        assertTrue("No work may escape the blocked single worker", started.isEmpty())
        delivery.awaitSize(1)
        assertTrue("Even rejection must wait for UI delivery", rejected.results.isEmpty())
        delivery.runAll()
        assertEquals(listOf("rejected"), rejected.results)
        assertTrue(rejectedRequest.isDisposed())
        assertReferencesReleased(rejectedRequest)

        release.countDown()
        assertTrue(finished.await(5, TimeUnit.SECONDS))
        awaitWorkerIdle()
        delivery.runAll()
        assertEquals(List(MAX_PENDING) { "comment-translation-test" }, started)
        accepted.forEach { assertEquals(listOf("available"), it.results) }
    }

    @Test
    fun aRejectedRequestCanBeRetiredBeforeItsQueuedCallbackRuns() {
        val release = holdWorker()
        val recipient = Recipient()
        val pending = List(MAX_PENDING) { submit("Pending $it", recipient) {} }
        val rejected = submit("Rejected", recipient) {}
        delivery.awaitSize(1)

        rejected.dispose()
        pending.forEach { it.dispose() }

        assertEquals(0, worker.queue.size)
        assertEquals(0, delivery.size)
        assertReferencesReleased(rejected)
        release.countDown()
        awaitWorkerIdle()
        delivery.runAll()
        assertTrue(recipient.results.isEmpty())
    }

    @Test
    fun cancellationRunsCleanupOnceAndLateResourcesAreReleasedImmediately() {
        val release = holdWorker()
        val recipient = Recipient()
        val request = submit("Cancelled session", recipient) {}
        val cleanup = AtomicInteger()
        val lateCleanup = AtomicInteger()
        request.onCancel { cleanup.incrementAndGet() }

        request.dispose()
        request.dispose()
        request.onCancel { lateCleanup.incrementAndGet() }

        assertEquals(1, cleanup.get())
        assertEquals(1, lateCleanup.get())
        assertReferencesReleased(request)
        release.countDown()
        awaitWorkerIdle()
        assertTrue(recipient.results.isEmpty())
    }

    @Test
    fun onlyTheFirstResultIsDeliveredAndCompletionReleasesTheRequest() {
        val recipient = Recipient()
        val request = submit("Completed comment", recipient) {
            it.deliver { callback -> callback.results += "first" }
            it.deliver { callback -> callback.results += "duplicate" }
        }
        awaitWorkerIdle()
        assertEquals(1, delivery.size)
        delivery.runAll()
        request.deliver { callback -> callback.results += "after completion" }
        request.dispose()

        assertEquals(listOf("first"), recipient.results)
        assertEquals(0, delivery.size)
        assertTrue(request.isDisposed())
        assertReferencesReleased(request)
    }

    private fun submit(
        text: String,
        recipient: Recipient,
        work: (CommentTranslationRequest<Recipient>) -> Unit
    ): CommentTranslationRequest<Recipient> = scheduler.submit(
        text,
        recipient,
        { it.results += "rejected" },
        work
    ).also(requests::add)

    private fun holdWorker(): CountDownLatch {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1).also(gates::add)
        worker.execute {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        assertTrue("Blocking work did not start", entered.await(5, TimeUnit.SECONDS))
        return release
    }

    private fun awaitWorkerIdle() {
        worker.submit {}.get(5, TimeUnit.SECONDS)
    }

    private fun assertReferencesReleased(request: CommentTranslationRequest<*>) {
        assertNull(request.text)
        for (name in listOf("inputText", "callback", "result", "removeWork")) {
            val field = request.javaClass.getDeclaredField(name).apply { isAccessible = true }
            assertNull("Disposed request must not retain $name", field.get(request))
        }
    }

    private class Recipient {
        val results = CopyOnWriteArrayList<String>()
    }

    private class QueuedDelivery : CommentTranslationScheduler.Delivery {
        private val lock = Object()
        private val tasks = ArrayDeque<Runnable>()

        val size: Int get() = synchronized(lock) { tasks.size }

        override fun post(runnable: Runnable) {
            synchronized(lock) {
                tasks.addLast(runnable)
                lock.notifyAll()
            }
        }

        override fun remove(runnable: Runnable) {
            synchronized(lock) { tasks.remove(runnable) }
        }

        fun awaitSize(expected: Int) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            synchronized(lock) {
                while (tasks.size < expected) {
                    val remaining = deadline - System.nanoTime()
                    assertTrue("Timed out waiting for UI delivery", remaining > 0)
                    TimeUnit.NANOSECONDS.timedWait(lock, remaining)
                }
            }
        }

        fun runAll() {
            while (true) {
                val task = synchronized(lock) { tasks.pollFirst() } ?: return
                task.run()
            }
        }

        fun clear() {
            synchronized(lock) { tasks.clear() }
        }
    }

    companion object {
        private const val MAX_PENDING = 2
    }
}
