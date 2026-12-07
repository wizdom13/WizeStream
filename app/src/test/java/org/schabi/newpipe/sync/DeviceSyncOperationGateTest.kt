/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.sync

import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSyncOperationGateTest {
    @Test
    fun retirementInterruptsTheOwnerBeforeWaitingForManagerMonitor() {
        val gate = DeviceSyncOperationGate()
        val manager = Any()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val sync = executor.submit<Int> {
                synchronized(manager) {
                    gate.run {
                        entered.countDown()
                        release.await()
                        1
                    }
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val stop = executor.submit<Int> {
                gate.retire { synchronized(manager) { 2 } }
            }
            assertEquals(2, stop.get(5, TimeUnit.SECONDS).toInt())
            val failure = assertThrows(ExecutionException::class.java) { sync.get(5, TimeUnit.SECONDS) }
            assertTrue(failure.cause is InterruptedException)
            assertEquals(3, synchronized(manager) { gate.run { 3 } })
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun pendingRetirementRejectsNewWorkAndReleasesGateAfterFailure() {
        val gate = DeviceSyncOperationGate()
        assertThrows(IllegalStateException::class.java) {
            gate.retire {
                assertThrows(InterruptedException::class.java) { gate.run { 1 } }
                throw IllegalStateException("stop failed")
            }
        }
        assertEquals(2, gate.run { 2 })
    }

    @Test
    fun swallowedThreadInterruptCannotPublishASuccessfulResult() {
        val gate = DeviceSyncOperationGate()
        val entered = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val sync = executor.submit<Int> {
                gate.run {
                    entered.countDown()
                    try {
                        CountDownLatch(1).await()
                    } catch (_: InterruptedException) {
                        interrupted.countDown()
                    }
                    1
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            gate.retire { assertTrue(interrupted.await(5, TimeUnit.SECONDS)) }
            val failure = assertThrows(ExecutionException::class.java) { sync.get(5, TimeUnit.SECONDS) }
            assertTrue(failure.cause is InterruptedException)
        } finally {
            executor.shutdownNow()
        }
    }
}
