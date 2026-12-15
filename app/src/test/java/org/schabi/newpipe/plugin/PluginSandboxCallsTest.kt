/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSandboxCallsTest {
    @Test
    fun retirementReleasesWaiterEvenWhenRemoteWorkIgnoresInterruption() {
        val calls = PluginSandboxCalls()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(2)
        try {
            val waiter = workers.submit<Boolean> {
                try {
                    calls.await(workers, 30) {
                        started.countDown()
                        while (release.count > 0) {
                            try {
                                release.await()
                            } catch (_: InterruptedException) {
                                // Model a Binder call that remains blocked until the process exits.
                            }
                        }
                    }
                    false
                } catch (_: CancellationException) {
                    true
                }
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            calls.retire()
            calls.retire()
            assertTrue(waiter.get(5, TimeUnit.SECONDS))
            assertEquals(1L, release.count)
        } finally {
            release.countDown()
            workers.shutdownNow()
        }
    }

    @Test
    fun retirementBeforeDispatchNeverRunsTheOperation() {
        val calls = PluginSandboxCalls()
        var ran = false
        val retireFirst = Executor {
            calls.retire()
            it.run()
        }
        repeat(2) {
            assertThrows(CancellationException::class.java) {
                calls.await(retireFirst, 1) { ran = true }
            }
        }
        assertFalse(ran)
    }

    @Test
    fun timedOutWorkCannotStartLate() {
        val calls = PluginSandboxCalls()
        lateinit var deferred: Runnable
        var ran = false
        assertThrows(TimeoutException::class.java) {
            calls.await(Executor { deferred = it }, 0) { ran = true }
        }
        deferred.run()
        assertFalse(ran)
        assertEquals("ok", calls.await(Executor { it.run() }, 1) { "ok" })
    }
}
