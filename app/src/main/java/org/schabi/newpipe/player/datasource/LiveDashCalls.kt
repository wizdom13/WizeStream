/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.datasource

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Debug-only DASH telemetry. Keep the managed client's pool, dispatcher and route policy. */
internal class LiveDashCalls(
    private val manifest: Boolean,
    private val currentClient: () -> OkHttpClient,
    private val emit: (String) -> Unit
) : Call.Factory {
    private var origin: OkHttpClient? = null
    private var traced: OkHttpClient? = null

    @Synchronized
    override fun newCall(request: Request): Call {
        val current = currentClient()
        if (origin !== current) {
            traced = current.newBuilder().eventListenerFactory { Trace(manifest, emit) }.build()
            origin = current
        }
        return checkNotNull(traced).newCall(request)
    }

    // One bounded summary per call, including redirects and connection attempts.
    // Never log addresses, request data, response text or exception messages.
    private class Trace(
        private val manifest: Boolean,
        private val emit: (String) -> Unit
    ) : EventListener() {
        private val started = System.nanoTime()
        private val connects = AtomicInteger()
        private val tls = AtomicInteger()
        private var acquired = 0
        private var connectionId = 0
        private var closeRequested = false
        private var status = 0

        override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
            connects.incrementAndGet()
        }

        override fun secureConnectStart(call: Call) {
            tls.incrementAndGet()
        }

        override fun connectionAcquired(call: Call, connection: Connection) {
            acquired++
            connectionId = System.identityHashCode(connection)
        }

        override fun responseHeadersEnd(call: Call, response: Response) {
            status = response.code
            if (response.header("Connection").equals("close", ignoreCase = true)) closeRequested = true
        }

        override fun callEnd(call: Call) = finish("end")

        override fun callFailed(call: Call, ioe: IOException) = finish(if (call.isCanceled()) "canceled" else "failed")

        private fun finish(result: String) {
            val kind = if (manifest) "manifest" else "chunk"
            val duration = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            emit(
                "Live DASH kind=$kind result=$result durationMs=$duration status=$status " +
                    "connects=${connects.get()} tls=${tls.get()} acquired=$acquired " +
                    "connection=$connectionId closeRequested=$closeRequested"
            )
        }
    }
}
