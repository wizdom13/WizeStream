/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.stations

import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import okio.Source
import org.schabi.newpipe.local.tv.tvUrl
import org.schabi.newpipe.player.datasource.ManagedMediaHttp

internal enum class StationStatus { AVAILABLE, UNAVAILABLE, UNKNOWN }

internal data class StationCheckEntry(val key: String, val name: String, val urls: List<String>)

internal data class StationCheckResult(val status: StationStatus, val checkedAt: Long)

/** Explicit selection only, bounded parallelism, no stored credentials or persistent scan results. */
internal object StationAvailabilityChecks {
    const val MAX_SELECTION = 250
    const val CONCURRENCY = 4
    private const val MAX_ALTERNATIVES = 3
    private const val MAX_SAMPLE = 4096L

    suspend fun run(
        entries: List<StationCheckEntry>,
        probe: suspend (String) -> StationStatus = ::probeMedia,
        result: (StationCheckEntry, StationCheckResult) -> Unit
    ) = coroutineScope {
        val distinct = entries.distinctBy { it.key }
        require(distinct.size <= MAX_SELECTION)
        val cursor = AtomicInteger()
        repeat(minOf(CONCURRENCY, distinct.size)) {
            launch {
                while (true) {
                    ensureActive()
                    val entry = distinct.getOrNull(cursor.getAndIncrement()) ?: break
                    val status = checkEntry(entry, probe)
                    ensureActive()
                    result(entry, StationCheckResult(status, System.currentTimeMillis()))
                }
            }
        }
    }

    internal suspend fun checkEntry(entry: StationCheckEntry, probe: suspend (String) -> StationStatus): StationStatus {
        val urls = entry.urls.distinct()
        if (urls.isEmpty()) return StationStatus.UNKNOWN
        var allUnavailable = urls.size <= MAX_ALTERNATIVES
        for (url in urls.take(MAX_ALTERNATIVES)) {
            val status = probe(url)
            if (status == StationStatus.AVAILABLE) return status
            if (status != StationStatus.UNAVAILABLE) allUnavailable = false
        }
        return if (allUnavailable) StationStatus.UNAVAILABLE else StationStatus.UNKNOWN
    }

    private suspend fun probeMedia(value: String): StationStatus {
        val url = tvUrl(value) ?: return StationStatus.UNKNOWN
        return suspendCancellableCoroutine { continuation ->
            val call = try {
                ManagedMediaHttp.stationAvailabilityCall(Request.Builder().url(url).build())
            } catch (_: RuntimeException) {
                continuation.resume(StationStatus.UNKNOWN)
                return@suspendCancellableCoroutine
            }
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resume(StationStatus.UNKNOWN)
                }

                override fun onResponse(call: Call, response: Response) {
                    val status = try {
                        response.use {
                            when {
                                it.code == 404 || it.code == 410 -> StationStatus.UNAVAILABLE
                                !it.isSuccessful -> StationStatus.UNKNOWN
                                else -> readSample(it.body.contentType()?.toString(), it.body.source())
                            }
                        }
                    } catch (_: IOException) {
                        StationStatus.UNKNOWN
                    } catch (_: RuntimeException) {
                        StationStatus.UNKNOWN
                    }
                    if (continuation.isActive) continuation.resume(status)
                }
            })
        }
    }

    /**
     * A network read may return only part of the playlist header. Keep the existing
     * byte and call-time limits and stop early for ordinary audio and video streams.
     */
    internal fun readSample(contentType: String?, source: Source): StationStatus {
        val sample = Buffer()
        var inspectAt = 1L
        while (sample.size < MAX_SAMPLE) {
            if (source.read(sample, MAX_SAMPLE - sample.size) <= 0) break
            if (sample.size >= inspectAt) {
                val bytes = sample.snapshot().toByteArray()
                val prefix = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
                if (prefix.startsWith("<") || prefix.startsWith("{")) return StationStatus.UNKNOWN
                if (classify(contentType, bytes) == StationStatus.AVAILABLE) return StationStatus.AVAILABLE
                inspectAt = sample.size * 2
            }
        }
        return classify(contentType, sample.readByteArray())
    }

    internal fun classify(contentType: String?, sample: ByteArray): StationStatus {
        if (sample.isEmpty()) return StationStatus.UNKNOWN
        val type = contentType.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
        val prefix = sample.toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
        if (prefix.isEmpty()) return StationStatus.UNKNOWN
        if (prefix.startsWith("#EXTM3U") &&
            (prefix.contains("#EXTINF:") || prefix.contains("#EXT-X-STREAM-INF:"))
        ) {
            return StationStatus.AVAILABLE
        }
        if (type.contains("mpegurl") || prefix.startsWith("#")) return StationStatus.UNKNOWN
        return if ((type.startsWith("audio/") || type.startsWith("video/")) &&
            !prefix.startsWith("<") && !prefix.startsWith("{")
        ) {
            StationStatus.AVAILABLE
        } else {
            StationStatus.UNKNOWN
        }
    }
}
