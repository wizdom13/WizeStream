/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.diagnostics

import org.json.JSONArray
import org.json.JSONObject

/** Bounded numeric observations. No media identity, text, URI, or exception is accepted. */
internal class InlinePlaybackTrace(val startedAtMs: Long, val durationMs: Long = 30_000) {
    enum class End { COMPLETED, VIEW_LEFT, PLAYER_CHANGED, PROFILE_CHANGED, CLEARED, CAPTURE_FAILED }
    enum class Event { STATE, LOADING, FIRST_FRAME, DROPPED_VIDEO, LOAD_ERROR, PLAYER_ERROR, VIDEO_CODEC_ERROR }

    enum class Mode { VOD, NORMAL_LIVE, FULL_LIVE }
    enum class Codec { AVC, AV1, VP9, OTHER }

    data class Playback(
        val state: Int,
        val playWhenReady: Boolean,
        val playing: Boolean,
        val loading: Boolean,
        val positionMs: Long,
        val bufferedPositionMs: Long,
        val bufferedDurationMs: Long,
        val renderedVideoFrames: Int,
        val droppedVideoFrames: Int,
        val commentsVisible: Boolean,
        val refreshRateHz: Float,
        val mode: Mode = Mode.VOD,
        val codec: Codec = Codec.OTHER,
        val height: Int = 0,
        val speed: Float = 1f,
        val windowDurationMs: Long = 0L,
        val liveOffsetMs: Long = 0L
    )

    private data class Bucket(
        val second: Int,
        var callbacks: Int = 0,
        var intervals: Int = 0,
        var totalIntervalMs: Double = 0.0,
        var maximumIntervalMs: Double = 0.0,
        var overBudgetCallbacks: Int = 0,
        var mainResponses: Int = 0,
        var maximumMainDelayMs: Long = 0
    )
    private val transfers = ArrayDeque<JSONObject>()

    @Synchronized
    fun transfer(now: Long, track: Int, position: Long, length: Long, bytes: Long, duration: Long, status: Int) {
        if (!accept(now)) return
        if (transfers.size >= 256) transfers.removeFirst()
        transfers.addLast(
            JSONObject().put("elapsedMs", now - startedAtMs).put("trackType", track)
                .put("position", position).put("length", length).put("bytes", bytes)
                .put("durationMs", duration).put("errorStatus", status)
        )
    }

    private val buckets = sortedMapOf<Int, Bucket>()
    private val samples = mutableListOf<Pair<Long, Playback>>()
    private val events = ArrayDeque<Triple<Long, Event, Int>>()
    private var omittedEvents = 0
    private var lastFrameNanos: Long? = null
    private var lastFrameAtMs: Long? = null
    private var lastSampleSecond = -1L
    private var endedAtMs: Long? = null
    private var end: End? = null

    init {
        require(durationMs in 1_000..90_000)
    }

    @Synchronized
    fun isRecording(): Boolean = end == null

    @Synchronized
    fun frame(nowMs: Long, frameTimeNanos: Long, refreshRateHz: Float) {
        if (!accept(nowMs)) return
        val bucket = bucket(nowMs)
        bucket.callbacks++
        lastFrameNanos?.let { previous ->
            val interval = (frameTimeNanos - previous) / 1_000_000.0
            if (interval > 0) {
                bucket.intervals++
                bucket.totalIntervalMs += interval
                bucket.maximumIntervalMs = maxOf(bucket.maximumIntervalMs, interval)
                val refreshRate = refreshRateHz.takeIf { it.isFinite() && it in 1f..500f } ?: 60f
                // Callback gaps are a responsiveness signal, not GPU or decoder frame timing.
                if (interval > 1_500.0 / refreshRate) bucket.overBudgetCallbacks++
            }
        }
        lastFrameNanos = frameTimeNanos
        lastFrameAtMs = nowMs
    }

    @Synchronized
    fun mainResponse(nowMs: Long, postedAtMs: Long) {
        if (!accept(nowMs)) return
        bucket(nowMs).apply {
            mainResponses++
            maximumMainDelayMs = maxOf(maximumMainDelayMs, (nowMs - postedAtMs).coerceAtLeast(0))
        }
    }

    @Synchronized
    fun sample(nowMs: Long, value: Playback) {
        if (!accept(nowMs)) return
        val second = (nowMs - startedAtMs) / 1_000
        if (second <= lastSampleSecond) return
        lastSampleSecond = second
        samples += (nowMs - startedAtMs) to value
    }

    @Synchronized
    fun event(nowMs: Long, type: Event, value: Int = 0) {
        if (!accept(nowMs)) return
        if (events.size == MAX_EVENTS) {
            events.removeFirst()
            omittedEvents++
        }
        events.addLast(Triple(nowMs - startedAtMs, type, value))
    }

    @Synchronized
    fun finish(reason: End, nowMs: Long, pendingMainAtMs: Long = 0) {
        if (end != null) return
        val ending = nowMs.coerceIn(startedAtMs, startedAtMs + durationMs)
        if (pendingMainAtMs > 0) {
            bucket(ending).apply {
                maximumMainDelayMs = maxOf(maximumMainDelayMs, (ending - pendingMainAtMs).coerceAtLeast(0))
            }
        }
        endedAtMs = ending
        end = reason
    }

    @Synchronized
    fun json(): JSONObject = JSONObject()
        .put("state", end?.name?.lowercase() ?: "capturing")
        .put("transfers", JSONArray(transfers.toList()))
        .put("durationMs", durationMs)
        .put("elapsedMs", endedAtMs?.minus(startedAtMs) ?: samples.lastOrNull()?.first ?: 0)
        .put("unfinishedFrameGapMs", endedAtMs?.let { endMs -> lastFrameAtMs?.let { endMs - it } } ?: 0)
        .put("omittedEvents", omittedEvents)
        .put(
            "uiSeconds",
            JSONArray().apply {
                buckets.values.forEach { bucket ->
                    put(
                        JSONObject()
                            .put("second", bucket.second)
                            .put("frameCallbacks", bucket.callbacks)
                            .put("meanCallbackIntervalMs", if (bucket.intervals == 0) 0.0 else bucket.totalIntervalMs / bucket.intervals)
                            .put("maxCallbackIntervalMs", bucket.maximumIntervalMs)
                            .put("overBudgetCallbacks", bucket.overBudgetCallbacks)
                            .put("mainResponses", bucket.mainResponses)
                            .put("maxMainDelayMs", bucket.maximumMainDelayMs)
                    )
                }
            }
        )
        .put(
            "playback",
            JSONArray().apply {
                samples.forEach { (elapsed, value) ->
                    put(
                        JSONObject()
                            .put("elapsedMs", elapsed)
                            .put("state", value.state)
                            .put("playWhenReady", value.playWhenReady)
                            .put("playing", value.playing)
                            .put("loading", value.loading)
                            .put("mode", value.mode.name)
                            .put("codec", value.codec.name)
                            .put("height", value.height)
                            .put("speed", value.speed)
                            .put("windowDurationMs", value.windowDurationMs)
                            .put("liveOffsetMs", value.liveOffsetMs)
                            .put("positionMs", value.positionMs)
                            .put("bufferedPositionMs", value.bufferedPositionMs)
                            .put("bufferedDurationMs", value.bufferedDurationMs)
                            .put("renderedVideoFrames", value.renderedVideoFrames)
                            .put("droppedVideoFrames", value.droppedVideoFrames)
                            .put("commentsVisible", value.commentsVisible)
                            .put("refreshRateHz", value.refreshRateHz.takeIf { it.isFinite() } ?: 0f)
                    )
                }
            }
        )
        .put(
            "events",
            JSONArray().apply {
                events.forEach { (elapsed, event, value) ->
                    put(JSONObject().put("elapsedMs", elapsed).put("event", event.name.lowercase()).put("value", value))
                }
            }
        )

    private fun accept(nowMs: Long): Boolean = end == null && nowMs >= startedAtMs && nowMs < startedAtMs + durationMs
    private fun bucket(nowMs: Long): Bucket {
        val second = ((nowMs - startedAtMs).coerceIn(0, durationMs - 1) / 1_000).toInt()
        return buckets.getOrPut(second) { Bucket(second) }
    }

    private companion object {
        const val MAX_EVENTS = 120
    }
}
