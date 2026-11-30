/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.network

import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousBackend
import us.shandian.giga.get.DownloadRequestHeaders

/** Fetches one caption resource with provider headers scoped to its redirect chain. */
internal object CaptionHttpSource {
    private const val MAX_REDIRECTS = 20
    private val redirectCodes = setOf(301, 302, 303, 307, 308)

    fun newCall(request: Request): Call = DownloaderImpl.getInstance().client.newBuilder()
        .apply {
            // The caption loop owns redirects and applies the backend policy before every hop.
            interceptors().removeAll { it is InvidiousInterceptor }
        }
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
        .newCall(request)

    fun read(
        content: String,
        headers: Map<String, String>,
        maxBytes: Int,
        cancelled: () -> Boolean,
        onCall: (Call) -> Unit,
        remoteCall: (Request) -> Call,
        readBytes: (InputStream) -> ByteArray
    ): ByteArray {
        var url = content.toHttpUrl()
        var requestHeaders = headers.toMap()
        for (redirect in 0..MAX_REDIRECTS) {
            if (cancelled()) throw CancellationException("Caption loading cancelled")
            InvidiousBackend.checkRequest(url.toUri())
            val request = Request.Builder().url(url).apply {
                requestHeaders.forEach { (name, value) -> header(name, value) }
            }.build()
            val call = remoteCall(request)
            onCall(call)
            if (cancelled()) {
                call.cancel()
                throw CancellationException("Caption loading cancelled")
            }
            call.execute().use { response ->
                if (response.code in redirectCodes) {
                    if (redirect == MAX_REDIRECTS) throw IOException("Too many caption redirects")
                    val location = response.header("Location") ?: throw IOException("Caption redirect has no destination")
                    val next = url.resolve(location) ?: throw IOException("Unsupported caption redirect")
                    InvidiousBackend.checkRedirect(url.toUri(), next.toUri())
                    requestHeaders = DownloadRequestHeaders.afterRedirect(requestHeaders, url.toUrl(), next.toUrl())
                    url = next
                } else {
                    check(response.isSuccessful) { "Caption HTTP ${response.code}" }
                    val body = response.body ?: throw IOException("Empty caption response")
                    require(body.contentLength() <= maxBytes) { "Caption file is too large" }
                    return body.byteStream().use(readBytes)
                }
            }
        }
        throw IOException("Too many caption redirects")
    }
}
