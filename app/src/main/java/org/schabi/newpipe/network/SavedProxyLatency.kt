/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.FutureTask
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Only the active proxy test may request a SOCKS connection through the selected endpoint. */
internal object SavedProxyLatency {
    private const val TIMEOUT_MS = 4_000
    private val executor = ThreadPoolExecutor(
        0,
        1,
        30,
        TimeUnit.SECONDS,
        SynchronousQueue()
    ) { task -> Thread(task, "saved-proxy-latency").apply { isDaemon = true } }

    sealed interface Result {
        data class Connected(val millis: Long) : Result
        data class Socks(val millis: Long, val outcome: SocksConnectionProbe.Outcome) : Result
        data object Unavailable : Result
    }

    fun measure(endpoint: SavedProxyEndpoint): Result = measure(endpoint, false)

    fun measureActive(endpoint: SavedProxyEndpoint): Result = measure(endpoint, endpoint.protocol == SavedProxyEndpoint.Protocol.SOCKS5)

    private fun measure(endpoint: SavedProxyEndpoint, socks: Boolean): Result {
        val cancelled = AtomicBoolean()
        val active = AtomicReference<Socket?>()
        val task = FutureTask<Result> {
            val close = {
                active.get()?.let { runCatching { it.close() } }
                Unit
            }
            val cancel = {
                cancelled.set(true)
                close()
            }
            try {
                VpnNetworkPolicy.socketLease(cancel, close).use { lease ->
                    lease.check()
                    if (cancelled.get()) return@FutureTask Result.Unavailable
                    val address = (lease.network?.getAllByName(endpoint.host) ?: InetAddress.getAllByName(endpoint.host)).firstOrNull()
                        ?: return@FutureTask Result.Unavailable
                    lease.check()
                    if (cancelled.get()) return@FutureTask Result.Unavailable
                    (lease.network?.socketFactory?.createSocket() ?: Socket(Proxy.NO_PROXY)).use { socket ->
                        active.set(socket)
                        lease.check()
                        if (cancelled.get()) return@FutureTask Result.Unavailable
                        var outcome: SocksConnectionProbe.Outcome? = null
                        val result = elapsed {
                            socket.connect(InetSocketAddress(address, endpoint.port), TIMEOUT_MS)
                            if (socks) {
                                lease.check()
                                socket.soTimeout = TIMEOUT_MS
                                outcome = SocksConnectionProbe.check(socket.getInputStream(), socket.getOutputStream())
                            }
                        }
                        lease.check()
                        if (cancelled.get()) return@FutureTask Result.Unavailable
                        outcome?.let { Result.Socks(result.millis, it) } ?: result
                    }
                }
            } catch (_: Exception) {
                Result.Unavailable
            } finally {
                active.set(null)
            }
        }
        return try {
            executor.execute(task)
            task.get(TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            cancelled.set(true)
            active.get()?.let { runCatching { it.close() } }
            task.cancel(true)
            Result.Unavailable
        }
    }

    internal fun elapsed(now: () -> Long = System::nanoTime, connect: () -> Unit): Result.Connected {
        val start = now()
        connect()
        return Result.Connected(TimeUnit.NANOSECONDS.toMillis((now() - start).coerceAtLeast(0)))
    }
}
