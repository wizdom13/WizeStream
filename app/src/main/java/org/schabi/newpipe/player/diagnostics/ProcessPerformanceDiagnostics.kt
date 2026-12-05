/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.diagnostics

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject
import org.schabi.newpipe.BuildConfig

/** Explicit debug-only, process-wide capture. No persistent service, wake lock or upload. */
object ProcessPerformanceDiagnostics {
    private const val INTERVAL_MS = 30_000L
    private val handler = Handler(Looper.getMainLooper())
    private var engine = WeakReference<ExoPlayer>(null)
    private var engineEpoch = 0L

    @Volatile
    private var session: Session? = null

    fun isAvailable(): Boolean = BuildConfig.DEBUG

    // Engine references are weak and accessed on the player's application thread.
    fun engineAttached(player: ExoPlayer) {
        if (!isAvailable()) return
        engine = WeakReference(player)
        engineEpoch++
    }

    fun engineDetached(player: ExoPlayer?) {
        if (engine.get() === player) engine.clear()
    }

    @Synchronized
    fun start(context: Context, minutes: Int): Boolean {
        if (!isAvailable() || (minutes != 30 && minutes != 60) || session?.trace?.isRecording() == true) return false
        val next = Session(context.applicationContext, SystemClock.elapsedRealtime(), minutes * 60_000L)
        session = next
        next.begin()
        return true
    }

    @Synchronized
    fun stop(): Boolean {
        val current = session ?: return false
        if (!current.trace.isRecording()) return false
        current.finish("stopped")
        return true
    }

    @Synchronized
    fun clear() {
        session?.finish("cleared")
        session = null
    }

    fun report(): String? = session?.trace?.json(SystemClock.elapsedRealtime())
        ?.put(
            "environment",
            JSONObject()
                .put("appVersion", BuildConfig.VERSION_NAME)
                .put("versionCode", BuildConfig.VERSION_CODE)
                .put("sdk", Build.VERSION.SDK_INT)
                .put("manufacturer", Build.MANUFACTURER.take(80))
                .put("model", Build.MODEL.take(80))
        )?.toString(2)

    private class Session(
        private val context: Context,
        private val startedAt: Long,
        private val duration: Long
    ) {
        val trace = ProcessPerformanceTrace(startedAt, duration, INTERVAL_MS)
        private val worker = ScheduledThreadPoolExecutor(1) {
            Thread(it, "performance-capture").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
        private val cpuStart = Process.getElapsedCpuTime()
        private val mainPendingAt = AtomicLong(-1)
        private val token = Any()

        @Volatile
        private var playback: ProcessPerformanceTrace.Playback? = null

        fun begin() {
            worker.scheduleWithFixedDelay(::sample, 0, INTERVAL_MS, TimeUnit.MILLISECONDS)
        }

        fun finish(reason: String) {
            trace.finish(reason, SystemClock.elapsedRealtime())
            worker.shutdownNow()
            handler.removeCallbacksAndMessages(token)
        }

        private fun requestPlayback(now: Long) {
            if (!mainPendingAt.compareAndSet(-1, now)) return
            handler.postAtTime(
                {
                    try {
                        if (session === this && trace.isRecording()) {
                            playback = runCatching { playbackSnapshot() }.getOrNull()
                        }
                    } finally {
                        mainPendingAt.set(-1)
                    }
                },
                token,
                SystemClock.uptimeMillis()
            )
        }

        private fun sample() {
            if (session !== this || !trace.isRecording()) return
            val now = SystemClock.elapsedRealtime()
            if (now - startedAt >= duration) {
                finish("completed")
                return
            }
            try {
                requestPlayback(now)
                val runtime = Runtime.getRuntime()
                val committed = runtime.totalMemory()
                val used = (committed - runtime.freeMemory()).coerceAtLeast(0)
                val native = runCatching { Debug.getNativeHeapAllocatedSize() }.getOrNull()
                val pss = runCatching { Debug.getPss() }.getOrNull()
                val gc = runCatching {
                    ProcessPerformanceTrace.GarbageCollection.fromRuntimeStats(Debug.getRuntimeStats())
                }.getOrNull()
                val threads = runCatching {
                    File("/proc/self/status").useLines { lines ->
                        lines.firstOrNull { it.startsWith("Threads:") }?.substringAfter(':')?.trim()?.toIntOrNull()
                    }
                }.getOrNull()
                val thermal = if (Build.VERSION.SDK_INT >= 29) {
                    runCatching { context.getSystemService(PowerManager::class.java)?.currentThermalStatus }.getOrNull()
                } else {
                    null
                }
                val battery = runCatching {
                    context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                        ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                        ?.takeUnless { it == Int.MIN_VALUE }
                }.getOrNull()
                val at = SystemClock.elapsedRealtime()
                if (at - startedAt >= duration) {
                    finish("completed")
                    return
                }
                trace.append(
                    ProcessPerformanceTrace.Sample(
                        at,
                        (Process.getElapsedCpuTime() - cpuStart).coerceAtLeast(0),
                        used,
                        committed,
                        runtime.maxMemory(),
                        native,
                        pss,
                        threads,
                        thermal,
                        battery,
                        playback?.takeIf { it.atMs in startedAt..at },
                        mainPendingAt.get().takeIf { it >= 0 }?.let { (at - it).coerceAtLeast(0) },
                        gc
                    )
                )
            } catch (_: Exception) {
                finish("capture_failed")
            }
        }
    }

    private fun playbackSnapshot(): ProcessPerformanceTrace.Playback {
        val now = SystemClock.elapsedRealtime()
        val player = engine.get() ?: return ProcessPerformanceTrace.Playback(now, engineEpoch, false)
        val video = player.videoDecoderCounters
        val audio = player.audioDecoderCounters
        video?.ensureUpdated()
        audio?.ensureUpdated()
        return ProcessPerformanceTrace.Playback(
            now,
            engineEpoch,
            true,
            player.playbackState,
            player.isPlaying,
            player.isLoading,
            player.totalBufferedDuration,
            player.videoSize.width,
            player.videoSize.height,
            video?.renderedOutputBufferCount,
            video?.droppedBufferCount,
            video?.decoderInitCount,
            video?.decoderReleaseCount,
            audio?.decoderInitCount,
            audio?.decoderReleaseCount
        )
    }
}
