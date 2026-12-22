/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.helper

import android.app.Application
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.preference.PreferenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.mediaitem.StreamInfoTag

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PlaybackBufferSettingsTest {
    private val preferences = PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication())
    private val streamingTimeline = SinglePeriodTimeline(60_000_000, true, false, false, null, MediaItem.fromUri("https://example.com/video.mp4"))

    @After
    fun clearPreferences() {
        preferences.edit().clear().commit()
    }

    @Test
    fun originalKeepsMedia3DefaultsAndInvalidCustomValuesCannotReachTheBuilder() {
        assertNull(PlaybackBufferSettings.configuration(preferences))
        val valid = PlaybackBufferSettings.customDefaults
        assertTrue(valid.isValid())
        for (invalid in listOf(
            valid.copy(minMs = 999), valid.copy(maxMs = 120_001), valid.copy(maxMs = valid.minMs - 1),
            valid.copy(startMs = 10_001), valid.copy(rebufferMs = 20_001), valid.copy(minMs = 1_000, rebufferMs = 2_000),
            valid.copy(memoryMiB = 7), valid.copy(memoryMiB = 129), valid.copy(prepareAhead = 3), valid.copy(prepareAhead = -1)
        )) {
            assertFalse(invalid.toString(), invalid.isValid())
            assertFalse(PlaybackBufferSettings.saveCustom(preferences, invalid))
        }
        assertNull(PlaybackBufferSettings.configuration(preferences))
        preferences.edit().putString(PlaybackBufferSettings.MODE, PlaybackBufferSettings.CUSTOM)
            .putInt(PlaybackBufferSettings.MAX, -1).commit()
        assertEquals(valid, PlaybackBufferSettings.configuration(preferences))
    }

    @Test
    fun unmeteredPreparationFailsClosedOnUnknownNetworksAndOffIsAlwaysOff() {
        val one = PlaybackBufferSettings.resilient
        assertEquals(1, PlaybackBufferSettings.preparationWindow(one, false))
        assertEquals(0, PlaybackBufferSettings.preparationWindow(one, true))
        assertEquals(0, PlaybackBufferSettings.preparationWindow(one, null))
        assertEquals(2, PlaybackBufferSettings.preparationWindow(one.copy(prepareAhead = 2, unmeteredOnly = false), true))
        assertEquals(0, PlaybackBufferSettings.preparationWindow(PlaybackBufferSettings.saver, false))
    }

    @Test
    fun selectedPresetChangesRealMedia3LoadingAndStartupDecisions() {
        val control = LoadController(PlaybackBufferSettings.createLoadControl(PlaybackBufferSettings.saver))
        control.onPrepared(PlayerId.UNSET)
        try {
            control.onTracksSelected(parameters(0), TrackGroupArray.EMPTY, emptyArray())
            assertTrue(control.shouldContinueLoading(parameters(0)))
            val periodId = MediaPeriodId(streamingTimeline.getUidOfPeriod(0))
            assertFalse(control.shouldContinuePreloading(PlayerId.UNSET, streamingTimeline, periodId, 0))
            assertFalse(control.shouldContinueLoading(parameters(16_000_000)))
            assertTrue(control.shouldContinuePreloading(PlayerId.UNSET, streamingTimeline, periodId, 0))
            assertFalse(control.shouldStartPlayback(parameters(500_000)))
            assertTrue(control.shouldStartPlayback(parameters(1_000_000)))
            assertFalse(control.shouldStartPlayback(parameters(2_000_000, rebuffering = true)))
            assertTrue(control.shouldStartPlayback(parameters(3_000_000, rebuffering = true)))
            val allocator = control.getAllocator(PlayerId.UNSET)
            val allocations = List(16 * 1024 * 1024 / allocator.individualAllocationLength) { allocator.allocate() }
            try {
                // The memory target stops additional loading even before the time minimum.
                assertFalse(control.shouldContinueLoading(parameters(2_000_000)))
            } finally {
                allocations.forEach(allocator::release)
            }
        } finally {
            control.onReleased(PlayerId.UNSET)
        }
    }

    @Test
    fun shortVideosCanResumeWhenLessThanTheRebufferThresholdRemains() {
        for (preset in listOf(PlaybackBufferSettings.RESILIENT, PlaybackBufferSettings.CUSTOM)) {
            preferences.edit().putString(PlaybackBufferSettings.MODE, preset).putInt(PlaybackBufferSettings.REBUFFER, 20_000).commit()
            val control = PlaybackBufferSettings.controller(RuntimeEnvironment.getApplication())
            control.onPrepared(PlayerId.UNSET)
            try {
                for (seconds in listOf(15, 30, 60, 180)) {
                    val tail = video(seconds, remaining = 4, buffered = 2)
                    control.onTracksSelected(tail, TrackGroupArray.EMPTY, emptyArray())
                    assertTrue(control.shouldStartPlayback(tail))
                    assertTrue(control.shouldStartPlayback(video(seconds, remaining = 1, buffered = 1)))
                    assertFalse(control.shouldStartPlayback(video(seconds, remaining = 4, buffered = 0)))
                    assertFalse(control.shouldStartPlayback(video(seconds, remaining = 4, buffered = 1)))
                }
                assertTrue(control.shouldStartPlayback(video(60, remaining = 8, buffered = 4, speed = 2f)))
                assertFalse(control.shouldStartPlayback(video(60, remaining = 25, buffered = 2)))
                assertFalse(control.shouldStartPlayback(video(60, remaining = 4, buffered = 2, service = 1)))
                assertFalse(control.shouldStartPlayback(video(60, remaining = 4, buffered = 2, type = StreamType.LIVE_STREAM)))
                assertFalse(control.shouldStartPlayback(video(60, remaining = 1, buffered = 1, rebuffering = false, speed = 2f)))
                if (preset == PlaybackBufferSettings.CUSTOM) {
                    assertTrue(control.shouldStartPlayback(video(60, remaining = 10, buffered = 2)))
                }
            } finally {
                control.onReleased(PlayerId.UNSET)
            }
        }
    }

    @Test
    fun originalAndDataSaverRetainTheirRebufferDecisions() {
        for (preset in listOf(PlaybackBufferSettings.ORIGINAL, PlaybackBufferSettings.DATA_SAVER)) {
            preferences.edit().putString(PlaybackBufferSettings.MODE, preset).commit()
            val control = PlaybackBufferSettings.controller(RuntimeEnvironment.getApplication())
            control.onPrepared(PlayerId.UNSET)
            try {
                val tail = video(30, remaining = 1, buffered = 1)
                control.onTracksSelected(tail, TrackGroupArray.EMPTY, emptyArray())
                assertFalse(control.shouldStartPlayback(tail))
            } finally {
                control.onReleased(PlayerId.UNSET)
            }
        }
    }

    private fun video(
        seconds: Int,
        remaining: Int,
        buffered: Int,
        speed: Float = 1f,
        service: Int = 0,
        type: StreamType = StreamType.VIDEO_STREAM,
        rebuffering: Boolean = true
    ): LoadControl.Parameters {
        val info = StreamInfo(service, "short", "https://www.youtube.com/watch?v=short", "Short").apply { streamType = type }
        val item = MediaItem.Builder().setUri("https://example.com/video.mp4").setTag(StreamInfoTag.of(info)).build()
        val timeline = SinglePeriodTimeline(seconds * 1_000_000L, true, false, false, null, item)
        return LoadControl.Parameters(
            PlayerId.UNSET, timeline, MediaPeriodId(timeline.getUidOfPeriod(0)), (seconds - remaining) * 1_000_000L,
            buffered * 1_000_000L, speed, true, rebuffering, C.TIME_UNSET, C.TIME_UNSET
        )
    }

    private fun parameters(bufferedUs: Long, rebuffering: Boolean = false) = LoadControl.Parameters(
        PlayerId.UNSET, streamingTimeline, MediaPeriodId(streamingTimeline.getUidOfPeriod(0)), 0, bufferedUs, 1f,
        true, rebuffering, C.TIME_UNSET, C.TIME_UNSET
    )
}
