/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.network

import android.util.Log
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.IOException
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.schabi.newpipe.DownloaderImpl

/** Retired clients cannot reuse a previous proxy route while its idle sockets close off main. */
internal class ProxyConnectionGeneration : Interceptor {
    @Volatile private var retired = false

    fun retire() {
        retired = true
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        if (retired) throw IOException("Proxy settings changed before this request started; retry with the current client")
        return chain.proceed(chain.request())
    }
}

internal object ProxyConnectionRefresh {
    private val pending = linkedSetOf<ConnectionPool>()
    private var draining = false

    @JvmStatic
    fun configure(builder: OkHttpClient.Builder): OkHttpClient.Builder = builder.apply {
        interceptors().removeAll { it is ProxyConnectionGeneration }
        interceptors().add(0, ProxyConnectionGeneration())
    }

    /** The caller publishes the returned client through a volatile field before refresh returns. */
    @JvmStatic
    fun replace(previous: OkHttpClient): OkHttpClient {
        val replacement = configure(previous.newBuilder()).connectionPool(ConnectionPool()).build()
        previous.interceptors.filterIsInstance<ProxyConnectionGeneration>().forEach { it.retire() }
        evictIdle(previous.connectionPool)
        return replacement
    }

    private fun evictIdle(pool: ConnectionPool) {
        // In-flight exchanges may finish normally; their retired client cannot start another call.
        if (pool.idleConnectionCount() == 0) return
        synchronized(pending) {
            pending.add(pool)
            if (draining) return
            draining = true
        }
        Schedulers.io().scheduleDirect {
            while (true) {
                val next = synchronized(pending) {
                    if (pending.isEmpty()) {
                        draining = false
                        return@scheduleDirect
                    }
                    pending.first().also { pending.remove(it) }
                }
                try {
                    next.evictAll()
                } catch (error: Exception) {
                    // The generation was already retired, so a failed close cannot revive its route.
                    Log.w("ProxyConnectionRefresh", "Could not close an idle connection pool", error)
                }
            }
        }
    }
}

/** Long-lived consumers such as Coil resolve the current generation for each new call. */
internal object DownloaderCallFactory : Call.Factory {
    override fun newCall(request: Request): Call = DownloaderImpl.getInstance().client.newCall(request)
}
