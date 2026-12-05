/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.diagnostics

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ProcessPerformanceTraceTest {
    @Test
    fun boundedSamplingRejectsDuplicateAndLateSamples() {
        val trace = ProcessPerformanceTrace(10_000, 3_600_000, 30_000)
        assertFalse(trace.append(sample(9_999)))
        repeat(121) { index ->
            val now = 10_000L + index * 30_000L
            assertTrue(trace.append(sample(now)))
            assertFalse(trace.append(sample(now)))
        }
        assertFalse(trace.append(sample(3_610_001)))
        trace.finish("completed", 3_620_000)
        val json = trace.json(3_630_000)
        assertEquals(121, json.getJSONArray("samples").length())
        assertEquals(3_600_000L, json.getLong("elapsedMs"))
        assertEquals("completed", json.getString("state"))
        assertTrue(json.toString().length < 128_000)
    }

    @Test
    fun stopFreezesReportAndUnknownMeasurementsStayNull() {
        val trace = ProcessPerformanceTrace(100, 1_800_000, 30_000)
        assertTrue(trace.append(sample(100)))
        trace.finish("stopped", 10_000)
        val before = trace.json(10_000).toString()
        assertFalse(trace.append(sample(30_100)))
        trace.finish("cleared", 40_100)
        assertEquals(before, trace.json(50_100).toString())
        val entry = trace.json(50_100).getJSONArray("samples").getJSONObject(0)
        assertTrue(entry.isNull("thermalStatus"))
        assertTrue(entry.isNull("pssKiB"))
        assertTrue(entry.isNull("artGcCount"))
        assertTrue(entry.isNull("artGcTimeMs"))
        assertTrue(entry.isNull("artBlockingGcCount"))
        assertTrue(entry.isNull("artBlockingGcTimeMs"))
        assertFalse(entry.has("playback"))
        assertFalse(trace.isRecording())
    }

    @Test
    fun playbackTimestampAndEngineEpochKeepOldCountersDistinguishable() {
        val trace = ProcessPerformanceTrace(100, 1_800_000, 30_000)
        val playback = ProcessPerformanceTrace.Playback(100, 7, true, renderedFrames = 5)
        assertTrue(trace.append(sample(200).copy(playback = playback)))
        assertTrue(trace.append(sample(30_200).copy(playback = playback, pendingMainMs = 28_000)))
        val later = trace.json(30_200).getJSONArray("samples").getJSONObject(1)
        assertEquals(30_100L, later.getLong("elapsedMs"))
        assertEquals(0L, later.getJSONObject("playback").getLong("observedElapsedMs"))
        assertEquals(7L, later.getJSONObject("playback").getLong("engineEpoch"))
        assertEquals(28_000L, later.getLong("pendingMainMs"))
    }

    @Test
    fun gcStatsReportOnlyNonnegativeCumulativeNumericCounters() {
        val trace = ProcessPerformanceTrace(100, 1_800_000, 30_000)
        val stats = ProcessPerformanceTrace.GarbageCollection.fromRuntimeStats(
            mapOf(
                "art.gc.gc-count" to "120",
                "art.gc.gc-time" to "340",
                "art.gc.blocking-gc-count" to "-1",
                "art.gc.blocking-gc-time" to "not available",
                "unrelated" to "private fixture"
            )
        )
        assertTrue(trace.append(sample(100).copy(gc = stats)))
        val entry = trace.json(100).getJSONArray("samples").getJSONObject(0)
        assertEquals(120L, entry.getLong("artGcCount"))
        assertEquals(340L, entry.getLong("artGcTimeMs"))
        assertTrue(entry.isNull("artBlockingGcCount"))
        assertTrue(entry.isNull("artBlockingGcTimeMs"))
        assertFalse(entry.toString().contains("private fixture"))
    }

    private fun sample(at: Long) = ProcessPerformanceTrace.Sample(
        at, 10, 20, 30, 40, null, null, null, null, null, null, null
    )
}
