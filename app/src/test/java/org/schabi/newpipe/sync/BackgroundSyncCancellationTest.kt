/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.sync

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundSyncCancellationTest {
    @Test
    fun stoppedBeforeAdmissionDoesNotStartWork() {
        val cancellation = BackgroundSyncCancellation()
        cancellation.stop()
        var called = false
        val failure = runCatching { cancellation.run { called = true } }.exceptionOrNull()
        assertTrue(failure is InterruptedException)
        assertFalse(called)
    }

    @Test
    fun stopInterruptsOnlyOwningWorkerAndDoesNotLeaveItsInterruptSet() {
        val cancellation = BackgroundSyncCancellation()
        val entered = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val cancelled = AtomicBoolean()
        val interruptLeaked = AtomicBoolean()
        val worker = thread {
            try {
                cancellation.run {
                    entered.countDown()
                    CountDownLatch(1).await()
                }
            } catch (_: InterruptedException) {
                cancelled.set(true)
            } finally {
                interruptLeaked.set(Thread.currentThread().isInterrupted)
                finished.countDown()
            }
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            cancellation.stop()
            assertTrue(finished.await(5, TimeUnit.SECONDS))
            assertTrue(cancelled.get())
            assertFalse(interruptLeaked.get())
            assertFalse(Thread.currentThread().isInterrupted)
        } finally {
            worker.interrupt()
            worker.join(5_000)
        }
    }
}
