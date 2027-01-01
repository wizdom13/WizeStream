/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.cast.CastSession.StartupStage
import org.schabi.newpipe.cast.CastSession.State

class CastSessionTest {
    @Test
    fun aReceiverThatNeverCallsBackTimesOutWithoutHandingOffPlayback() {
        val f = Fixture()
        assertFalse(f.session.isConnected)
        f.scheduler.advanceBy(CastSession.CONNECT_TIMEOUT_MILLIS - 1)
        assertTrue(f.failures.isEmpty())
        f.scheduler.advanceBy(1)
        assertEquals(listOf(StartupStage.CONNECT to State.CONNECTING), f.failures)
        assertEquals(State.FAILED, f.session.state)
        assertFalse(f.session.isStarting)
        assertEquals(0, f.confirmations)
        assertFalse(f.session.connected())
        f.session.playback(State.PLAYING)
        f.scheduler.advanceBy(120_000)
        assertEquals(1, f.failures.size)
        assertEquals(0, f.confirmations)
    }

    @Test
    fun bufferingAndPausedStatusCannotKeepAnUnstartedLoadAlive() {
        val f = Fixture()
        assertTrue(f.session.connected())
        assertTrue(f.session.isConnected)
        f.session.playback(State.IDLE)
        f.scheduler.advanceBy(10_000)
        f.session.playback(State.BUFFERING)
        f.scheduler.advanceBy(10_000)
        f.session.playback(State.PAUSED)
        f.scheduler.advanceBy(10_000)
        assertTrue(f.failures.isEmpty())
        f.scheduler.advanceBy(30_000)
        assertEquals(listOf(StartupStage.LOAD to State.PAUSED), f.failures)
        assertEquals(0, f.confirmations)
    }

    @Test
    fun oldConnectionTimerCannotFailANewLoadEvenIfAlreadyQueued() {
        val f = Fixture()
        val oldTimer = f.scheduler.tasks.single()
        f.scheduler.advanceBy(5_000)
        assertTrue(f.session.connected())
        assertFalse(f.session.connected())
        oldTimer.action()
        assertTrue(f.failures.isEmpty())
        f.scheduler.advanceBy(CastSession.LOAD_TIMEOUT_MILLIS - 1)
        assertTrue(f.failures.isEmpty())
        f.scheduler.advanceBy(1)
        assertEquals(listOf(StartupStage.LOAD to State.LOADING), f.failures)
    }

    @Test
    fun playingCompletesHandoffOnceAndCancelsEvenAnAlreadyQueuedDeadline() {
        val f = Fixture()
        // A stale receiver PLAYING event before Connected cannot pause local playback.
        f.session.playback(State.PLAYING)
        assertEquals(0, f.confirmations)
        f.session.connected()
        assertEquals(12.5, f.session.resumePositionSeconds(), 0.0)
        val oldTimer = f.scheduler.tasks.last()
        f.session.playback(State.PLAYING)
        f.session.playback(State.PLAYING)
        oldTimer.action()
        f.scheduler.advanceBy(120_000)
        assertEquals(1, f.confirmations)
        assertTrue(f.failures.isEmpty())
        assertFalse(f.session.isStarting)
        assertEquals(0.0, f.session.resumePositionSeconds(), 0.0)
        f.session.playback(State.PAUSED)
        assertTrue(f.session.isConnected)
    }

    @Test
    fun failureAndDisconnectCancelStartupAndMakeLateEventsInert() {
        listOf(false, true).forEach { failure ->
            val f = Fixture()
            f.session.connected()
            val oldTimer = f.scheduler.tasks.last()
            if (failure) {
                assertEquals(State.LOADING, f.session.fail())
                assertNull(f.session.fail())
            } else {
                f.session.disconnect()
            }
            f.session.connecting()
            assertFalse(f.session.connected())
            f.session.playback(State.PLAYING)
            oldTimer.action()
            f.scheduler.advanceBy(120_000)
            assertTrue(f.failures.isEmpty())
            assertFalse(f.session.isConnected)
            assertFalse(f.session.isStarting)
            assertEquals(0, f.confirmations)
        }
    }

    @Test
    fun repeatedConnectionCallbacksDoNotMoveTheConnectionDeadline() {
        val f = Fixture()
        f.scheduler.advanceBy(10_000)
        f.session.connecting()
        f.session.start()
        f.scheduler.advanceBy(5_000)
        assertEquals(listOf(StartupStage.CONNECT to State.CONNECTING), f.failures)
    }

    @Test
    fun reconnectsShareABoundedOverallStartupWindow() {
        val f = Fixture()
        f.scheduler.advanceBy(10_000)
        f.session.connected()
        f.scheduler.advanceBy(10_000)
        f.session.connecting()
        assertFalse(f.session.isConnected)
        f.session.playback(State.PLAYING)
        f.scheduler.advanceBy(10_000)
        f.session.connected()
        f.scheduler.advanceBy(10_000)
        f.session.connecting()
        f.scheduler.advanceBy(10_000)
        f.session.connected()
        f.scheduler.advanceBy(15_000)
        f.session.connecting()
        f.scheduler.advanceBy(CastSession.STARTUP_TIMEOUT_MILLIS - f.scheduler.now - 1)
        assertTrue(f.failures.isEmpty())
        f.scheduler.advanceBy(1)
        assertEquals(listOf(StartupStage.RECONNECT to State.CONNECTING), f.failures)
        assertEquals(0, f.confirmations)
    }

    @Test
    fun reconnectAfterSuccessHasABoundedRecoveryWithoutRepeatingHandoff() {
        val f = Fixture()
        f.session.connected()
        f.session.playback(State.PLAYING)
        f.scheduler.advanceBy(120_000)
        f.session.connecting()
        f.session.connected()
        f.session.playback(State.PLAYING)
        assertEquals(1, f.confirmations)
        f.session.connecting()
        f.scheduler.advanceBy(CastSession.CONNECT_TIMEOUT_MILLIS)
        assertEquals(listOf(StartupStage.RECONNECT to State.CONNECTING), f.failures)
        assertEquals(1, f.confirmations)
    }

    @Test
    fun disconnectFromLoadingObserverDoesNotRequestMediaOrRearmDeadline() {
        val scheduler = Scheduler()
        val failures = mutableListOf<Pair<StartupStage, State>>()
        var confirmations = 0
        lateinit var session: CastSession
        session = CastSession(
            PlaybackHandoff({ 12.5 }) { confirmations++ },
            { scheduler.now },
            scheduler::schedule,
            { if (session.state == State.LOADING) session.disconnect() },
            { stage, state -> failures += stage to state }
        )
        session.start()
        assertFalse(session.connected())
        assertEquals(State.DISCONNECTED, session.state)
        assertFalse(session.isStarting)
        assertTrue(scheduler.tasks.all { it.cancelled })
        scheduler.advanceBy(120_000)
        assertTrue(failures.isEmpty())
        assertEquals(0, confirmations)
    }

    @Test
    fun reconnectObserverCanDisconnectWithoutLeavingAnActiveTimer() {
        val scheduler = Scheduler()
        var stopOnReconnect = false
        lateinit var session: CastSession
        session = CastSession(
            null,
            { scheduler.now },
            scheduler::schedule,
            { if (stopOnReconnect && session.state == State.CONNECTING) session.disconnect() },
            { _, _ -> error("Retired session timed out") }
        )
        session.start()
        assertTrue(session.connected())
        session.playback(State.PLAYING)
        stopOnReconnect = true
        session.connecting()
        assertEquals(State.DISCONNECTED, session.state)
        assertFalse(session.isStarting)
        assertTrue(scheduler.tasks.all { it.cancelled })
        scheduler.advanceBy(120_000)
    }

    @Test
    fun chromecastReconnectionAndLoadShareTheOriginalNinetySeconds() {
        var retries = 0
        val f = Fixture(chromecast = true) {
            retries++
            true
        }
        f.scheduler.advanceBy(29_999)
        assertEquals(0, retries)
        assertTrue(f.failures.isEmpty())
        f.scheduler.advanceBy(1)
        assertEquals(1, retries)
        f.scheduler.advanceBy(25_000)
        assertTrue(f.session.connected())
        f.scheduler.advanceBy(34_999)
        assertTrue(f.failures.isEmpty())
        f.scheduler.advanceBy(1)
        assertEquals(listOf(StartupStage.LOAD to State.LOADING), f.failures)
        assertEquals(0, f.confirmations)
    }

    @Test
    fun noRetryDuringLoadOrAfterRemotePlaybackOrForFCast() {
        val f = Fixture(chromecast = true) { error("Should not restart a load") }
        f.session.connected()
        f.scheduler.advanceBy(60_000)
        assertEquals(listOf(StartupStage.LOAD to State.LOADING), f.failures)

        val playing = Fixture(chromecast = true) { error("Should not replay from the beginning") }
        playing.session.connected()
        playing.session.playback(State.PLAYING)
        playing.session.connecting()
        playing.scheduler.advanceBy(30_000)
        assertEquals(listOf(StartupStage.RECONNECT to State.CONNECTING), playing.failures)
        assertEquals(1, playing.confirmations)

        val other = Fixture { error("FCast keeps its existing deadline") }
        other.scheduler.advanceBy(15_000)
        assertEquals(listOf(StartupStage.CONNECT to State.CONNECTING), other.failures)
    }

    @Test
    fun sdkRetryDoesNotResetConnectionTimerOrAllowRetryAfterCancellation() {
        val f = Fixture(chromecast = true) { error("Should not retry after stop") }
        f.scheduler.advanceBy(20_000)
        f.session.connecting(reconnecting = true)
        f.session.disconnect()
        f.scheduler.advanceBy(90_000)
        assertTrue(f.failures.isEmpty())

        val pending = Fixture(chromecast = true)
        pending.scheduler.advanceBy(29_000)
        pending.session.connecting(reconnecting = true)
        pending.scheduler.advanceBy(1000)
        assertEquals(listOf(StartupStage.RECONNECT to State.CONNECTING), pending.failures)
    }

    private class Fixture(chromecast: Boolean = false, retry: () -> Boolean = { false }) {
        val scheduler = Scheduler()
        val failures = mutableListOf<Pair<StartupStage, State>>()
        var confirmations = 0
        val session = CastSession(
            PlaybackHandoff({ 12.5 }) { confirmations++ },
            { scheduler.now },
            scheduler::schedule,
            {},
            { stage, state -> failures += stage to state },
            chromecast,
            retry
        ).apply { start() }
    }

    private class Scheduler {
        var now = 0L
        val tasks = mutableListOf<Task>()

        fun schedule(delay: Long, action: () -> Unit): AutoCloseable {
            val task = Task(now + delay, action)
            tasks += task
            return AutoCloseable { task.cancelled = true }
        }

        fun advanceBy(duration: Long) {
            val end = now + duration
            while (true) {
                val next = tasks.filter { !it.cancelled && it.at <= end }.minByOrNull { it.at } ?: break
                now = next.at
                next.cancelled = true
                next.action()
            }
            now = end
        }

        class Task(val at: Long, val action: () -> Unit, var cancelled: Boolean = false)
    }
}
