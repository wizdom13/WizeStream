/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

/** Host-side bookkeeping only; Binder scheduling and cancellation are separate concerns. */
internal class PluginSandboxRequestLedger(
    private val generation: Long,
    private val policy: PluginSandboxBrokerPolicy,
    private val elapsedMillis: () -> Long,
    private val timeoutMillis: Long = 15_000,
    private val maxInFlight: Int = 16
) {
    private data class Pending(val request: PluginSandboxWire.Request, val startedAt: Long)

    private val pending = mutableMapOf<Long, Pending>()
    private var nextId = 1L
    private var retired = false

    init {
        require(generation > 0)
        require(timeoutMillis in 1..60_000)
        require(maxInFlight in 1..32)
    }

    /** The caller must serialize the validated request through PluginSandboxWire. */
    @Synchronized
    fun begin(operation: Int, value: String): PluginSandboxWire.Request? {
        require(operation == PluginSandboxWire.SEARCH || operation == PluginSandboxWire.STREAM)
        if (!isCurrent()) return null
        val now = elapsedMillis()
        prune(now)
        if (pending.size >= maxInFlight || nextId == Long.MAX_VALUE) return null
        val request = PluginSandboxWire.Request(generation, nextId, operation, value)
        PluginSandboxWire.validateRequest(request)
        nextId++
        pending[request.id] = Pending(request, now)
        return request
    }

    /** Call only after wire validation; a response can be accepted at most once. */
    @Synchronized
    fun accept(response: PluginSandboxWire.Response): Boolean {
        if (!isCurrent()) return false
        prune(elapsedMillis())
        val request = pending[response.id]?.request ?: return false
        if (response.generation != generation || response.operation != request.operation) return false
        pending.remove(request.id)
        return true
    }

    @Synchronized
    fun cancel(request: PluginSandboxWire.Request): Boolean {
        if (!isCurrent()) return false
        prune(elapsedMillis())
        if (pending[request.id]?.request != request) return false
        pending.remove(request.id)
        return true
    }

    /** Retirement is permanent; a replacement runtime must have a new generation. */
    @Synchronized
    fun retire() {
        retired = true
        pending.clear()
        policy.revoke()
    }

    private fun isCurrent(): Boolean {
        if (!retired && !policy.allowsResponse(generation)) retire()
        return !retired
    }

    private fun prune(now: Long) {
        pending.entries.removeAll { (_, item) ->
            val elapsed = now - item.startedAt
            elapsed < 0 || elapsed >= timeoutMillis
        }
    }
}
