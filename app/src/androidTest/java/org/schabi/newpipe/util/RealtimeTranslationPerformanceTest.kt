/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.content.Context
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.core.os.ConfigurationCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import io.reactivex.rxjava3.disposables.Disposable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Native measurements for a deterministic overload workload and, when installed,
 * the actual device translation model. Timing and heap observations are not thresholds.
 */
@RunWith(AndroidJUnit4::class)
class RealtimeTranslationPerformanceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private class Backend {
        data class Work(val callback: (String?) -> Unit)

        var current: Work? = null
            private set
        var started = 0
            private set

        fun request(text: String, callback: (String?) -> Unit): Disposable {
            check(text.isNotBlank() && current == null)
            val work = Work(callback)
            current = work
            started++
            return Disposable.fromAction {
                if (current === work) current = null
            }
        }

        fun finish() {
            val work = requireNotNull(current)
            current = null
            work.callback("translated")
        }
    }

    @Test
    fun nativeBurstRecordsBoundedStateHeapAndMainThreadWork() {
        val backend = Backend()
        lateinit var session: RealtimeTranslationSession
        var changes = 0
        instrumentation.runOnMainSync {
            session = RealtimeTranslationSession(
                backend::request,
                { 0L },
                { _, _ -> Disposable.empty() },
                { "en" },
                { changes++ }
            )
        }
        val initialHeap = heapBytes()
        val initialPss = Debug.getPss()
        var peakHeap = initialHeap
        var peakPss = initialPss
        var maximumBatchNanos = 0L
        val start = SystemClock.elapsedRealtimeNanos()
        try {
            repeat(BATCHES) { batch ->
                instrumentation.runOnMainSync {
                    val batchStart = SystemClock.elapsedRealtimeNanos()
                    repeat(BATCH_SIZE) { index ->
                        session.offer("message $batch:$index", 10000L)
                    }
                    assertTrue(session.hasActiveRequest)
                    assertEquals(RealtimeTranslationSession.MAX_PENDING, session.pendingCount)
                    while (backend.current != null) {
                        backend.finish()
                    }
                    assertEquals(0, session.pendingCount)
                    assertFalse(session.hasActiveRequest)
                    assertTrue(session.cacheCount <= RealtimeTranslationSession.MAX_CACHE)
                    if (batch % 5 == 0) {
                        session.offer("retired $batch", 10000L)
                        val late = requireNotNull(backend.current).callback
                        val before = changes
                        session.reset()
                        late("late result")
                        assertEquals(before, changes)
                        assertEquals(0, session.cacheCount)
                        assertEquals(0, session.pendingCount)
                        assertFalse(session.hasActiveRequest)
                    }
                    maximumBatchNanos = maxOf(maximumBatchNanos, SystemClock.elapsedRealtimeNanos() - batchStart)
                }
                peakHeap = maxOf(peakHeap, heapBytes())
                peakPss = maxOf(peakPss, Debug.getPss())
            }
        } finally {
            instrumentation.runOnMainSync {
                session.close()
                assertEquals(0, session.cacheCount)
                assertEquals(0, session.pendingCount)
                assertFalse(session.hasActiveRequest)
            }
        }
        assertEquals(BATCHES * (RealtimeTranslationSession.MAX_PENDING + 1) + BATCHES / 5, backend.started)
        Log.i(
            TAG,
            "synthetic inputs=${BATCHES * BATCH_SIZE} backendRequests=${backend.started} " +
                "elapsedMs=${(SystemClock.elapsedRealtimeNanos() - start) / 1000000} " +
                "maxMainBatchMs=${maximumBatchNanos / 1000000.0} " +
                "heapBytes=$initialHeap/$peakHeap/${heapBytes()} " +
                "pssKiB=$initialPss/$peakPss/${Debug.getPss()}"
        )
    }

    @Test
    @SdkSuppress(minSdkVersion = 31)
    fun recordDeviceTranslationLatencyWhenACompatibleModelIsAvailable() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val locale = ConfigurationCompat.getLocales(context.resources.configuration)[0]
        val source = if (locale?.language == "ja") {
            "This is a short caption for a translation performance test."
        } else {
            "これは翻訳の性能を測定するための短い字幕です。"
        }
        val checked = CountDownLatch(1)
        val available = AtomicBoolean()
        var availability: Disposable? = null
        try {
            instrumentation.runOnMainSync {
                availability = CommentTranslationProvider.requestAvailability(context, source) {
                    available.set(it)
                    checked.countDown()
                }
            }
            val capabilityAvailable = checked.await(5, TimeUnit.SECONDS) && available.get()
            if (!capabilityAvailable) Log.i(TAG, "real backend: compatible model unavailable")
            assumeTrue("No confirmed on-device capability for fixture language pair", capabilityAvailable)
        } finally {
            instrumentation.runOnMainSync { availability?.dispose() }
        }

        val elapsed = ArrayList<Long>()
        var fallbacks = 0
        repeat(3) {
            val translated = CountDownLatch(1)
            lateinit var session: RealtimeTranslationSession
            val started = SystemClock.elapsedRealtimeNanos()
            try {
                instrumentation.runOnMainSync {
                    session = RealtimeTranslationSession.create(context, Runnable { translated.countDown() })
                    session.offer(source, SystemClock.elapsedRealtime() + RealtimeTranslationSession.MAX_REQUEST_MS)
                }
                if (translated.await(2500, TimeUnit.MILLISECONDS)) {
                    elapsed.add((SystemClock.elapsedRealtimeNanos() - started) / 1000000L)
                } else {
                    fallbacks++
                }
            } finally {
                instrumentation.runOnMainSync { session.close() }
            }
        }
        Log.i(TAG, "real backend: translatedMs=$elapsed fallbacks=$fallbacks heapBytes=${heapBytes()} pssKiB=${Debug.getPss()}")
        assertEquals(3, elapsed.size + fallbacks)
    }

    private fun heapBytes(): Long = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }

    companion object {
        private const val TAG = "RealtimeTranslationPerf"
        private const val BATCHES = 20
        private const val BATCH_SIZE = 500
    }
}
