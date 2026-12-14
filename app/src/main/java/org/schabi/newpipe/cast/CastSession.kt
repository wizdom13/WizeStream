/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.cast

/** One receiver session. Its owner serializes events and deadlines on the main thread. */
internal class CastSession(
    private var handoff: PlaybackHandoff?,
    private val now: () -> Long,
    private val schedule: (Long, () -> Unit) -> AutoCloseable,
    private val changed: () -> Unit,
    private val timedOut: (StartupStage, State) -> Unit
) {
    enum class State { CONNECTING, LOADING, BUFFERING, PLAYING, PAUSED, IDLE, ENDED, FAILED, DISCONNECTED }
    enum class StartupStage { CONNECT, LOAD }

    @Volatile
    var state = State.CONNECTING
        private set

    private var started = false
    private var startupDeadline: Long? = null
    private var deadline: AutoCloseable? = null
    private var deadlineGeneration = 0L

    val isConnected: Boolean
        get() = state in CONNECTED_STATES
    val isStarting: Boolean
        get() = startupDeadline != null
    private val isFinished: Boolean
        get() = state == State.FAILED || state == State.DISCONNECTED

    fun start() {
        if (started || isFinished) return
        started = true
        startupDeadline = now() + STARTUP_TIMEOUT_MILLIS
        armDeadline(StartupStage.CONNECT, CONNECT_TIMEOUT_MILLIS)
        changed()
    }

    fun connecting() {
        if (!started || isFinished || state == State.CONNECTING) return
        // Repeated reconnects before playback share the original overall deadline.
        if (startupDeadline == null) startupDeadline = now() + STARTUP_TIMEOUT_MILLIS
        state = State.CONNECTING
        armDeadline(StartupStage.CONNECT, CONNECT_TIMEOUT_MILLIS)
        changed()
    }

    /** True only for the first Connected event in this connection cycle. */
    fun connected(): Boolean {
        if (!started || isFinished || state != State.CONNECTING) return false
        state = State.LOADING
        armDeadline(StartupStage.LOAD, LOAD_TIMEOUT_MILLIS)
        changed()
        // An observer can synchronously disconnect or replace this session.
        return state == State.LOADING && isStarting
    }

    fun resumePositionSeconds(): Double = handoff?.resumePositionSeconds() ?: 0.0

    fun playback(next: State) {
        if (!isConnected || next !in PLAYBACK_STATES) return
        if (next == State.PLAYING) finishStartup()
        update(next)
        if (next == State.PLAYING) {
            val pending = handoff
            handoff = null
            pending?.confirmRemotePlayback()
        }
    }

    /** Returns the last observed state once, for an allowlisted failure report. */
    fun fail(): State? {
        if (isFinished) return null
        val previous = state
        finishStartup()
        cancelHandoff()
        update(State.FAILED)
        return previous
    }

    fun disconnect() {
        finishStartup()
        cancelHandoff()
        if (!isFinished) update(State.DISCONNECTED)
    }

    private fun armDeadline(stage: StartupStage, phaseTimeout: Long) {
        cancelDeadline()
        val generation = deadlineGeneration
        val delay = minOf(phaseTimeout, (startupDeadline!! - now()).coerceAtLeast(0L))
        deadline = schedule(delay) {
            // Removing a timer cannot retract a callback already queued by its scheduler.
            if (generation == deadlineGeneration && !isFinished) {
                val previous = fail() ?: return@schedule
                timedOut(stage, previous)
            }
        }
    }

    private fun cancelDeadline() {
        deadlineGeneration++
        deadline?.close()
        deadline = null
    }

    private fun finishStartup() {
        cancelDeadline()
        startupDeadline = null
    }

    private fun cancelHandoff() {
        handoff?.cancel()
        handoff = null
    }

    private fun update(next: State) {
        if (state != next) {
            state = next
            changed()
        }
    }

    companion object {
        const val CONNECT_TIMEOUT_MILLIS = 15_000L
        const val LOAD_TIMEOUT_MILLIS = 60_000L
        const val STARTUP_TIMEOUT_MILLIS = CONNECT_TIMEOUT_MILLIS + LOAD_TIMEOUT_MILLIS
        private val PLAYBACK_STATES = setOf(State.BUFFERING, State.PLAYING, State.PAUSED, State.IDLE, State.ENDED)
        private val CONNECTED_STATES = PLAYBACK_STATES + State.LOADING
    }
}
