/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.sync

import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncControllerOwnershipTest {
    @Test
    fun successfulDialTransfersOwnershipToCaller() {
        val controller = Any()
        val closed = mutableListOf<Any>()
        val result = awaitSyncController(CompletableFuture.completedFuture(controller), 1) { closed.add(it) }

        assertSame(controller, result)
        assertTrue(closed.isEmpty())
    }

    @Test
    fun timedOutDialClosesLateControllerExactlyOnce() {
        val future = CompletableFuture<Any>()
        val closed = mutableListOf<Any>()
        assertThrows(TimeoutException::class.java) {
            awaitSyncController(future, 0) { closed.add(it) }
        }
        val controller = Any()
        assertTrue(future.complete(controller))
        assertEquals(listOf(controller), closed)
    }

    @Test
    fun failedDialPreservesOriginalErrorWithoutClosingNonexistentController() {
        val failure = IllegalStateException("Connection closed")
        val future = CompletableFuture<Any>().apply { completeExceptionally(failure) }
        val closed = mutableListOf<Any>()
        val error = assertThrows(ExecutionException::class.java) {
            awaitSyncController(future, 0) { closed.add(it) }
        }
        assertSame(failure, error.cause)
        assertTrue(closed.isEmpty())
    }

    @Test
    fun interruptedDialPreservesInterruptAndRetiresLateController() {
        val future = CompletableFuture<Any>()
        val closed = mutableListOf<Any>()
        try {
            Thread.currentThread().interrupt()
            assertThrows(InterruptedException::class.java) {
                awaitSyncController(future, 1) { closed.add(it) }
            }
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
        val controller = Any()
        future.complete(controller)
        assertEquals(listOf(controller), closed)
    }
}
