/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Keeps recording from a worker when the main thread cannot deliver an instrumentation callback. */
internal class HistoryNavigationTrace(context: Context, name: String) : Closeable {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "History navigation watchdog").apply { isDaemon = true }
    }
    private val running = AtomicBoolean(true)
    private val pendingSince = AtomicLong()
    private val navigationStarted = AtomicLong(Long.MAX_VALUE)
    private val maximumDelay = AtomicLong()
    private val maximumFrameGap = AtomicLong()
    private val started = SystemClock.uptimeMillis()
    private val output = File(
        context.getExternalFilesDir("history-navigation") ?: File(context.filesDir, "history-navigation"),
        "$name-${System.currentTimeMillis()}.txt"
    )

    @Volatile private var phase = "activity startup"
    private var lastStackAt = 0L
    private var lastFrameAt = 0L
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running.get()) return
            val now = SystemClock.uptimeMillis()
            if (lastFrameAt >= navigationStarted.get()) {
                maximumFrameGap.set(maxOf(maximumFrameGap.get(), now - lastFrameAt))
            }
            lastFrameAt = now
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        check(output.parentFile!!.mkdirs() || output.parentFile!!.isDirectory)
        append("device=${Build.MANUFACTURER} ${Build.MODEL} api=${Build.VERSION.SDK_INT} file=${output.name}")
        handler.post { Choreographer.getInstance().postFrameCallback(frameCallback) }
        worker.scheduleAtFixedRate(::sampleMainThread, 0, 100, TimeUnit.MILLISECONDS)
    }

    fun beginNavigation() {
        navigationStarted.set(SystemClock.uptimeMillis())
    }

    fun phase(label: String) {
        phase = label
        event("phase=$label")
    }

    fun event(message: String) {
        try {
            worker.execute { append(message) }
        } catch (_: RejectedExecutionException) {
            // A queued view callback can outlive ActivityScenario cleanup.
        }
    }

    /** Explicit checkpoints on the instrumentation thread, never the measured UI thread. */
    fun memory(label: String) {
        val runtime = Runtime.getRuntime()
        val committed = runtime.totalMemory()
        val used = (committed - runtime.freeMemory()).coerceAtLeast(0)
        val native = Debug.getNativeHeapAllocatedSize()
        val pss = Debug.getPss()
        val collections = Debug.getRuntimeStat("art.gc.gc-count")?.toLongOrNull()
        event(
            "memory phase=$label java_used_bytes=$used java_committed_bytes=$committed " +
                "java_max_bytes=${runtime.maxMemory()} native_allocated_bytes=$native pss_kib=$pss gc_count=$collections"
        )
    }

    fun dumpThreads(reason: String) {
        append("failure=$reason")
        Thread.getAllStackTraces().entries.sortedBy { it.key.name }.forEach { (thread, stack) ->
            append("thread=${thread.name} state=${thread.state}\n${stack.joinToString("\n") { "  at $it" }}", log = false)
        }
        Log.e(TAG, "$reason; thread stacks saved to ${output.absolutePath}")
    }

    fun summary(): String = "main_delay_ms=${maximumDelay.get()} frame_gap_ms=${maximumFrameGap.get()}"

    fun maximumMainDelayMillis(): Long = maximumDelay.get()

    private fun sampleMainThread() {
        if (!running.get()) return
        val now = SystemClock.uptimeMillis()
        val pending = pendingSince.get()
        if (pending == 0L) {
            pendingSince.set(now)
            handler.post {
                val sent = pendingSince.getAndSet(0)
                if (sent >= navigationStarted.get()) {
                    maximumDelay.set(maxOf(maximumDelay.get(), SystemClock.uptimeMillis() - sent))
                }
            }
        } else if (now - pending >= 1_000 && now - lastStackAt >= 1_000) {
            lastStackAt = now
            val main = Looper.getMainLooper().thread
            append("phase=$phase main_pending_ms=${now - pending} state=${main.state}\n${main.stackTrace.joinToString("\n") { "  at $it" }}")
        }
    }

    @Synchronized
    private fun append(message: String, log: Boolean = true) {
        val line = "elapsed_ms=${SystemClock.uptimeMillis() - started} $message"
        output.appendText("$line\n")
        if (log) Log.i(TAG, line)
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        handler.post { Choreographer.getInstance().removeFrameCallback(frameCallback) }
        event("complete ${summary()}")
        worker.shutdown()
        worker.awaitTermination(3, TimeUnit.SECONDS)
    }

    companion object {
        const val TAG = "HistoryNavigationBenchmark"
    }
}
