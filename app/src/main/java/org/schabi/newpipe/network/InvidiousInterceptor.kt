/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.network

import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousBackend

/** Check every Invidious redirect before resolving or connecting to its destination. */
class InvidiousInterceptor : Interceptor {
    @Throws(IOException::class)
    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        if (!InvidiousBackend.isEnabled()) return chain.proceed(request)
        val routed = if (InvidiousBackend.isYoutubeImageHost(request.url.host)) {
            InvidiousBackend.routeImage(request.url.toString(), InvidiousBackend.getInstance())
        } else {
            request.url.toString()
        }
        if (routed != request.url.toString()) {
            request = request.newBuilder().url(routed).removeHeader("Cookie")
                .removeHeader("Cookie2").removeHeader("Authorization").removeHeader("Proxy-Authorization")
                .removeHeader("Origin").removeHeader("Referer").build()
        }
        val followRedirects = request.tag(ExtractorRedirectOptions::class.java)?.followRedirects != false
        for (redirects in 0..20) {
            InvidiousBackend.checkRequest(request.url.toUri())
            val response = chain.proceed(request)
            val location = response.header("Location")
            if (!followRedirects || location == null || response.code !in setOf(301, 302, 303, 307, 308)) return response
            val target = request.url.resolve(location)
            response.close()
            if (target == null) throw IOException("Invalid redirect URL")
            InvidiousBackend.checkRedirect(request.url.toUri(), target.toUri())
            val redirected = request.newBuilder().url(target)
            if (!InvidiousBackend.sameOrigin(request.url.toUri(), target.toUri())) {
                redirected.removeHeader("Authorization").removeHeader("Cookie")
                    .removeHeader("Cookie2").removeHeader("Proxy-Authorization")
            }
            if (response.code != 307 && response.code != 308 && request.method != "HEAD") {
                redirected.method("GET", null).removeHeader("Content-Type")
                    .removeHeader("Content-Length").removeHeader("Transfer-Encoding")
            }
            request = redirected.build()
        }
        throw IOException("Too many redirects")
    }
}
