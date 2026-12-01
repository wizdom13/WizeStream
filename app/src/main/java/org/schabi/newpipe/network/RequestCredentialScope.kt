/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.network

import java.net.Proxy
import okhttp3.Connection
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/** Per-call state: caller credentials stay removed after the first origin change. */
class RequestCredentialScope : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        return chain.proceed(request.newBuilder().tag(Scope::class.java, Scope(request.url)).build())
    }

    private class Scope(private val origin: HttpUrl) {
        private var crossedOrigin = false

        fun sanitize(request: Request, proxy: Proxy?): Request {
            val destination = request.url
            crossedOrigin = crossedOrigin || origin.scheme != destination.scheme || origin.host != destination.host || origin.port != destination.port
            if (!crossedOrigin) return request
            return request.newBuilder().removeHeader("Cookie").removeHeader("Cookie2")
                .removeHeader("Authorization").apply {
                    // A proxy may challenge the redirected request. Its freshly generated
                    // hop credentials belong to that connected proxy, not the provider origin.
                    if (!ProxyAuthenticationScope.isGeneratedFor(request, proxy)) removeHeader("Proxy-Authorization")
                }.build()
        }
    }

    companion object {
        @JvmStatic
        fun sanitize(request: Request, connection: Connection?): Request = sanitizeForAuthentication(request, connection?.route()?.proxy)

        internal fun sanitizeForAuthentication(request: Request, proxy: Proxy?): Request = request.tag(Scope::class.java)?.sanitize(request, proxy) ?: request
    }
}
