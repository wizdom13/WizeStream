/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.network

import java.net.Proxy
import okhttp3.Request

/** Distinguish credentials issued by the configured proxy authenticator from caller headers. */
object ProxyAuthenticationScope {
    private class GeneratedCredential(val proxy: Proxy, val value: String)

    /** OkHttp restores pre-network headers on a response before invoking its authenticator. */
    @JvmStatic
    fun authenticationRequest(request: Request, proxy: Proxy?): Request = RequestCredentialScope.sanitizeForAuthentication(request, proxy)

    @JvmStatic
    fun markGenerated(request: Request, proxy: Proxy): Request {
        val value = request.headers("Proxy-Authorization").singleOrNull()
        val credential = value?.takeIf { proxy.type() == Proxy.Type.HTTP }
            ?.let { GeneratedCredential(proxy, it) }
        return request.newBuilder().tag(GeneratedCredential::class.java, credential).build()
    }

    /** A redirect or authenticator retry may use another route or overwrite the tagged header. */
    internal fun isGeneratedFor(request: Request, proxy: Proxy?): Boolean {
        val credential = request.tag(GeneratedCredential::class.java) ?: return false
        return proxy == credential.proxy && request.headers("Proxy-Authorization") == listOf(credential.value)
    }
}
