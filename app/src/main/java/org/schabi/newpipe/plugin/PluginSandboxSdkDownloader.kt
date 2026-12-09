/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response

/** Extractor SDK adapter in the isolated process. No local network client is constructed. */
internal class PluginSandboxSdkDownloader(private val network: PluginSandboxNetworkClient) : Downloader(), AutoCloseable {
    private val closed = AtomicBoolean()
    private val workers = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(4)
    ) { runnable -> Thread(runnable, "isolated-plugin-downloader").apply { isDaemon = true } }

    override fun execute(request: Request): Response {
        if (closed.get() || request.httpMethod() !in setOf("GET", "HEAD") ||
            request.dataToSend()?.isNotEmpty() == true ||
            request.headers().keys.any { !it.equals("Accept-Language", ignoreCase = true) }
        ) {
            throw IOException("Request is not supported by the isolated downloader")
        }
        val result = network.fetch(request.httpMethod(), request.url())
        if (closed.get()) throw IOException("Plugin downloader retired")
        return Response(result.status, "", emptyMap(), result.body.toString(Charsets.UTF_8), result.body, request.url())
    }

    override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall {
        if (closed.get()) throw IOException("Plugin downloader retired")
        val cancelled = AtomicBoolean()
        val call = object : CancellableCall(null) {
            override fun cancel() {
                cancelled.set(true)
            }

            override fun isCancelled(): Boolean = cancelled.get()
        }
        try {
            workers.execute {
                try {
                    if (!cancelled.get() && !closed.get()) {
                        val response = execute(request)
                        if (!cancelled.get() && !closed.get()) callback.onSuccess(response)
                    }
                } catch (_: Exception) {
                    if (!cancelled.get() && !closed.get()) callback.onError(IOException("Isolated plugin request failed"))
                } finally {
                    call.setFinished()
                }
            }
        } catch (_: RejectedExecutionException) {
            call.setFinished()
            throw IOException("Plugin downloader busy")
        }
        return call
    }

    override fun close() {
        closed.set(true)
        workers.shutdownNow()
    }
}
