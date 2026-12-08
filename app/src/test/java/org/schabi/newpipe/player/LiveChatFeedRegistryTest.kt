/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.bulletComments.BulletCommentsInfoItem

class LiveChatFeedRegistryTest {
    @Test
    fun fiveActiveSourcesDoNotEvictTheOldestCollector() = runBlocking {
        val started = Channel<String>(Channel.UNLIMITED)
        val stopped = Channel<String>(Channel.UNLIMITED)
        val registry = registry(started, stopped)
        val collectors = (1..5).map { index ->
            launch(start = CoroutineStart.UNDISPATCHED) {
                registry.messages(0, "source-$index").collect { }
            }
        }
        try {
            withTimeout(5_000) {
                assertEquals((1..5).map { "source-$it" }.toSet(), List(5) { started.receive() }.toSet())
            }
            assertEquals(5, registry.activeSourceCount())
            assertTrue(stopped.tryReceive().isFailure)
            registry.retry(0, "source-1")
            withTimeout(5_000) {
                assertEquals("source-1", stopped.receive())
                assertEquals("source-1", started.receive())
            }
        } finally {
            collectors.forEach { it.cancelAndJoin() }
        }
        assertEquals(0, registry.activeSourceCount())
        withTimeout(5_000) {
            assertEquals((1..5).map { "source-$it" }.toSet(), List(5) { stopped.receive() }.toSet())
        }
    }

    @Test
    fun sharedSourceLivesUntilItsLastCollectorAndReopensAfterRelease() = runBlocking {
        val started = Channel<String>(Channel.UNLIMITED)
        val stopped = Channel<String>(Channel.UNLIMITED)
        val registry = registry(started, stopped)
        val source = registry.messages(0, "shared")
        val first = launch(start = CoroutineStart.UNDISPATCHED) { source.collect { } }
        val second = launch(start = CoroutineStart.UNDISPATCHED) { source.collect { } }
        try {
            assertEquals("shared", withTimeout(5_000) { started.receive() })
            assertEquals(1, registry.activeSourceCount())
            first.cancelAndJoin()
            assertEquals(1, registry.activeSourceCount())
            assertTrue(stopped.tryReceive().isFailure)
            registry.retry(0, "shared")
            withTimeout(5_000) {
                assertEquals("shared", stopped.receive())
                assertEquals("shared", started.receive())
            }
        } finally {
            first.cancelAndJoin()
            second.cancelAndJoin()
        }
        assertEquals(0, registry.activeSourceCount())
        assertEquals("shared", withTimeout(5_000) { stopped.receive() })
        val reopened = launch(start = CoroutineStart.UNDISPATCHED) { source.collect { } }
        try {
            assertEquals("shared", withTimeout(5_000) { started.receive() })
            assertEquals(1, registry.activeSourceCount())
        } finally {
            reopened.cancelAndJoin()
        }
        assertEquals(0, registry.activeSourceCount())
    }

    @Test
    fun unexpectedUpstreamFailureDoesNotDisableManualRetry() = runBlocking {
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val results = Channel<Result<List<BulletCommentsInfoItem>>>(Channel.UNLIMITED)
        val registry = LiveChatFeedRegistry { _, _ ->
            if (attempts.incrementAndGet() == 1) throw java.io.IOException("fixture")
            flow {
                emit(Result.success(emptyList<BulletCommentsInfoItem>()))
                awaitCancellation()
            }
        }
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            registry.messages(0, "source").collect { results.send(it) }
        }
        try {
            withTimeout(5_000) {
                assertTrue(results.receive().isFailure)
                registry.retry(0, "source")
                assertTrue(results.receive().isSuccess)
            }
            assertEquals(2, attempts.get())
        } finally {
            collector.cancelAndJoin()
        }
    }

    private fun registry(started: Channel<String>, stopped: Channel<String>) = LiveChatFeedRegistry { _, url ->
        flow {
            started.send(url)
            try {
                emit(Result.success(emptyList<BulletCommentsInfoItem>()))
                awaitCancellation()
            } finally {
                stopped.trySend(url)
            }
        }
    }
}
