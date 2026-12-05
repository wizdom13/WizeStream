/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.diagnostics

import org.json.JSONArray
import org.json.JSONObject

/** Numeric process snapshots only; never accepts media, file or profile identifiers. */
internal class ProcessPerformanceTrace(
    private val startMs: Long,
    private val durationMs: Long,
    private val intervalMs: Long
) {
    init {
        require(durationMs in 1..3_600_000 && intervalMs >= 1_000)
    }

    private val limit = minOf(121, (durationMs / intervalMs + 1).toInt())
    private val samples = ArrayList<Sample>(limit)
    private var endMs: Long? = null
    private var state = "recording"

    data class Playback(
        val atMs: Long,
        val engineEpoch: Long,
        val attached: Boolean,
        val state: Int? = null,
        val playing: Boolean? = null,
        val loading: Boolean? = null,
        val bufferedMs: Long? = null,
        val width: Int? = null,
        val height: Int? = null,
        val renderedFrames: Int? = null,
        val droppedFrames: Int? = null,
        val videoDecoderInit: Int? = null,
        val videoDecoderRelease: Int? = null,
        val audioDecoderInit: Int? = null,
        val audioDecoderRelease: Int? = null
    )

    /** Cumulative ART counters since process start, not estimated per-frame pause times. */
    data class GarbageCollection(
        val count: Long?,
        val timeMs: Long?,
        val blockingCount: Long?,
        val blockingTimeMs: Long?
    ) {
        companion object {
            fun fromRuntimeStats(stats: Map<String, String>): GarbageCollection {
                fun counter(key: String): Long? = stats[key]?.toLongOrNull()?.takeIf { it >= 0 }
                return GarbageCollection(
                    counter("art.gc.gc-count"),
                    counter("art.gc.gc-time"),
                    counter("art.gc.blocking-gc-count"),
                    counter("art.gc.blocking-gc-time")
                )
            }
        }
    }

    data class Sample(
        val atMs: Long,
        val cpuMs: Long,
        val javaUsedBytes: Long,
        val javaCommittedBytes: Long,
        val javaMaxBytes: Long,
        val nativeAllocatedBytes: Long?,
        val pssKiB: Long?,
        val threads: Int?,
        val thermalStatus: Int?,
        val batteryTemperatureDeciC: Int?,
        val playback: Playback?,
        val pendingMainMs: Long?,
        val gc: GarbageCollection? = null
    )

    @Synchronized
    fun isRecording(): Boolean = endMs == null

    @Synchronized
    fun append(sample: Sample): Boolean {
        if (!isRecording() || sample.atMs < startMs || sample.atMs - startMs > durationMs ||
            samples.size >= limit || samples.lastOrNull()?.let { sample.atMs - it.atMs < intervalMs } == true
        ) {
            return false
        }
        samples.add(sample)
        return true
    }

    @Synchronized
    fun finish(reason: String, nowMs: Long) {
        if (!isRecording()) return
        endMs = nowMs.coerceIn(startMs, startMs + durationMs)
        state = reason
    }

    @Synchronized
    fun json(nowMs: Long): JSONObject {
        val entries = JSONArray()
        samples.forEach { sample ->
            val entry = JSONObject()
                .put("elapsedMs", sample.atMs - startMs)
                .put("processCpuMs", sample.cpuMs)
                .put("javaUsedBytes", sample.javaUsedBytes)
                .put("javaCommittedBytes", sample.javaCommittedBytes)
                .put("javaMaxBytes", sample.javaMaxBytes)
                .put("nativeAllocatedBytes", sample.nativeAllocatedBytes ?: JSONObject.NULL)
                .put("pssKiB", sample.pssKiB ?: JSONObject.NULL)
                .put("threads", sample.threads ?: JSONObject.NULL)
                .put("thermalStatus", sample.thermalStatus ?: JSONObject.NULL)
                .put("batteryTemperatureDeciC", sample.batteryTemperatureDeciC ?: JSONObject.NULL)
                .put("pendingMainMs", sample.pendingMainMs ?: JSONObject.NULL)
                .put("artGcCount", sample.gc?.count ?: JSONObject.NULL)
                .put("artGcTimeMs", sample.gc?.timeMs ?: JSONObject.NULL)
                .put("artBlockingGcCount", sample.gc?.blockingCount ?: JSONObject.NULL)
                .put("artBlockingGcTimeMs", sample.gc?.blockingTimeMs ?: JSONObject.NULL)
            sample.playback?.let { p ->
                entry.put(
                    "playback",
                    JSONObject()
                        .put("observedElapsedMs", p.atMs - startMs)
                        .put("engineEpoch", p.engineEpoch)
                        .put("attached", p.attached)
                        .put("state", p.state ?: JSONObject.NULL)
                        .put("playing", p.playing ?: JSONObject.NULL)
                        .put("loading", p.loading ?: JSONObject.NULL)
                        .put("bufferedMs", p.bufferedMs ?: JSONObject.NULL)
                        .put("width", p.width ?: JSONObject.NULL)
                        .put("height", p.height ?: JSONObject.NULL)
                        .put("renderedFrames", p.renderedFrames ?: JSONObject.NULL)
                        .put("droppedFrames", p.droppedFrames ?: JSONObject.NULL)
                        .put("videoDecoderInit", p.videoDecoderInit ?: JSONObject.NULL)
                        .put("videoDecoderRelease", p.videoDecoderRelease ?: JSONObject.NULL)
                        .put("audioDecoderInit", p.audioDecoderInit ?: JSONObject.NULL)
                        .put("audioDecoderRelease", p.audioDecoderRelease ?: JSONObject.NULL)
                )
            }
            entries.put(entry)
        }
        return JSONObject()
            .put("diagnostic", "process-performance")
            .put("formatVersion", 1)
            .put("state", state)
            .put("durationMs", durationMs)
            .put("intervalMs", intervalMs)
            .put("elapsedMs", (endMs ?: nowMs).coerceIn(startMs, startMs + durationMs) - startMs)
            .put("samples", entries)
    }
}
