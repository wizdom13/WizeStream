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
class InlinePlaybackTraceTest {
    @Test
    fun extendedTraceKeepsOneMinuteStallAndBoundsTransferDetails() {
        val trace = InlinePlaybackTrace(0, 90_000)
        repeat(300) { trace.transfer(it.toLong(), 1, 0, 100, 100, 10, 0) }
        trace.transfer(59_000, 1, 100, 200, 0, 300, 403)
        trace.sample(59_000, playing(58_900).copy(speed = 4.5f, mode = InlinePlaybackTrace.Mode.FULL_LIVE))
        trace.finish(InlinePlaybackTrace.End.COMPLETED, 90_000)
        trace.transfer(91_000, 1, 0, 0, 0, 0, 500)
        val json = trace.json()
        val transfers = json.getJSONArray("transfers")
        assertEquals(256, transfers.length())
        assertEquals(403, transfers.getJSONObject(255).getInt("errorStatus"))
        assertEquals("FULL_LIVE", json.getJSONArray("playback").getJSONObject(0).getString("mode"))
    }

    @Test
    fun correlatesUiDelaysWithPlaybackWithoutEquatingDecoderAndUiFrames() {
        val trace = InlinePlaybackTrace(1_000)
        trace.frame(1_000, 1_000_000_000, 60f)
        trace.frame(1_017, 1_017_000_000, 60f)
        trace.frame(1_117, 1_117_000_000, 60f)
        trace.mainResponse(1_120, 1_020)
        trace.sample(1_120, playing(position = 120, dropped = 0))
        trace.event(1_125, InlinePlaybackTrace.Event.STATE, 2)
        trace.sample(2_120, playing(position = 120, dropped = 4).copy(playing = false, loading = true))
        trace.finish(InlinePlaybackTrace.End.COMPLETED, 31_000)

        val report = trace.json()
        val ui = report.getJSONArray("uiSeconds").getJSONObject(0)
        assertEquals(3, ui.getInt("frameCallbacks"))
        assertEquals(100.0, ui.getDouble("maxCallbackIntervalMs"), 0.001)
        assertEquals(1, ui.getInt("overBudgetCallbacks"))
        assertEquals(100, ui.getLong("maxMainDelayMs"))
        val samples = report.getJSONArray("playback")
        assertEquals(0, samples.getJSONObject(0).getInt("droppedVideoFrames"))
        assertEquals(4, samples.getJSONObject(1).getInt("droppedVideoFrames"))
        assertEquals(120, samples.getJSONObject(1).getLong("positionMs"))
        assertTrue(samples.getJSONObject(1).getBoolean("commentsVisible"))
        assertEquals(125, report.getJSONArray("events").getJSONObject(0).getLong("elapsedMs"))
    }

    @Test
    fun boundsHighRateSamplesAndEventsAndIgnoresLateCallbacks() {
        val trace = InlinePlaybackTrace(1_000)
        repeat(40_000) { index ->
            val now = 1_000L + index
            trace.sample(now, playing(position = index.toLong()))
            trace.event(now, InlinePlaybackTrace.Event.LOADING, index % 2)
        }
        trace.finish(InlinePlaybackTrace.End.COMPLETED, 45_000)
        val report = trace.json()
        assertEquals(30, report.getJSONArray("playback").length())
        assertEquals(120, report.getJSONArray("events").length())
        assertEquals(29_880, report.getInt("omittedEvents"))
        assertEquals(30_000, report.getLong("elapsedMs"))
        assertFalse(trace.isRecording())

        val before = report.toString()
        trace.frame(45_001, 45_001_000_000, 60f)
        trace.mainResponse(45_002, 40_000)
        trace.event(45_003, InlinePlaybackTrace.Event.PLAYER_ERROR, 1000)
        trace.sample(45_004, playing(position = 45_004))
        trace.finish(InlinePlaybackTrace.End.CLEARED, 45_005)
        assertEquals(before, trace.json().toString())
        assertTrue(before.length < 64_000)
    }

    @Test
    fun completionRecordsAnOutstandingMainThreadPingEvenWhenNoCallbackArrives() {
        val trace = InlinePlaybackTrace(1_000, 5_000)
        trace.frame(1_100, 1_100_000_000, 120f)
        trace.finish(InlinePlaybackTrace.End.COMPLETED, 6_050, pendingMainAtMs = 2_000)
        val report = trace.json()
        assertEquals(4_900, report.getLong("unfinishedFrameGapMs"))
        assertEquals(4_000, report.getJSONArray("uiSeconds").getJSONObject(1).getLong("maxMainDelayMs"))
        assertEquals("completed", report.getString("state"))
    }

    @Test
    fun leavingTheViewStopsAtTheObservedTimeAndRefreshRateAffectsTheBudget() {
        val trace = InlinePlaybackTrace(10_000)
        trace.frame(10_000, 10_000_000_000, 120f)
        trace.frame(10_017, 10_017_000_000, 120f)
        trace.finish(InlinePlaybackTrace.End.VIEW_LEFT, 10_020)
        assertEquals("view_left", trace.json().getString("state"))
        assertEquals(20, trace.json().getLong("elapsedMs"))
        assertEquals(1, trace.json().getJSONArray("uiSeconds").getJSONObject(0).getInt("overBudgetCallbacks"))
    }

    private fun playing(position: Long, dropped: Int = 0) = InlinePlaybackTrace.Playback(
        state = 3,
        playWhenReady = true,
        playing = true,
        loading = false,
        positionMs = position,
        bufferedPositionMs = position + 5_000,
        bufferedDurationMs = 5_000,
        renderedVideoFrames = 20,
        droppedVideoFrames = dropped,
        commentsVisible = true,
        refreshRateHz = 60f
    )
}
