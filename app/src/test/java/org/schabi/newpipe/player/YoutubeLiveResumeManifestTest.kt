/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.dash.manifest.DashManifest
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.player.helper.YoutubeDashLiveManifestParser

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class YoutubeLiveResumeManifestTest {
    @Test
    fun zeroOriginBookmarksKeepTheSameSegmentAcrossParsedSlidingManifests() {
        val before = parse(firstTimestamp = 1_500, firstSegment = 251)
        val after = parse(firstTimestamp = 1_510, firstSegment = 256)
        // The real parser discards the positive MPD epoch but retains period and segment clocks.
        assertEquals(0L, before.availabilityStartTimeMs)
        assertEquals(0L, after.availabilityStartTimeMs)
        assertEquals(3_600_000L, before.getPeriod(0).startMs)
        assertEquals(1_000_000_000L, before.getPeriod(0).adaptationSets.single().representations.single().presentationTimeOffsetUs)
        assertEquals(C.TIME_UNSET, before.durationMs)

        val oldWindow = parsedWindow(before)
        val newWindow = parsedWindow(after)
        assertEquals(4_100_000L, oldWindow.windowStartTimeMs)
        assertEquals(4_110_000L, newWindow.windowStartTimeMs)
        val saved = requireNotNull(LiveResumePosition.capture(oldWindow, 30_000, 1_800_000_000_000, allowZeroPresentation = true))
        val restored = requireNotNull(saved.resolve(newWindow, allowZeroPresentation = true))
        assertEquals(20_000L, restored)

        val oldSegment = segmentAt(before, oldWindow, 30_000)
        val newSegment = segmentAt(after, newWindow, restored)
        assertEquals("https://example.test/chunk-266.m4s", oldSegment)
        assertEquals(oldSegment, newSegment)
        assertEquals(4_130_000L, newWindow.windowStartTimeMs + restored)
    }

    private fun parse(firstTimestamp: Int, firstSegment: Int): DashManifest {
        val xml = """
            <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="dynamic"
              availabilityStartTime="2026-11-29T12:00:00Z" mediaPresentationDuration="PT5000S"
              minimumUpdatePeriod="PT1S" minBufferTime="PT2S">
              <Period id="broadcast" start="PT3600S"><AdaptationSet contentType="video">
                <Representation id="video" mimeType="video/mp4" codecs="avc1.42c00a"
                  bandwidth="2000" width="64" height="64">
                  <SegmentTemplate timescale="1" presentationTimeOffset="1000"
                    initialization="init.m4s" media="chunk-${'$'}Number${'$'}.m4s" startNumber="$firstSegment">
                    <SegmentTimeline><S t="$firstTimestamp" d="2" r="59"/></SegmentTimeline>
                  </SegmentTemplate>
                </Representation>
              </AdaptationSet></Period>
            </MPD>
        """.trimIndent()
        return YoutubeDashLiveManifestParser().parse(Uri.parse("https://example.test/live.mpd"), ByteArrayInputStream(xml.toByteArray()))
    }

    /** DASH window coordinates use the parsed presentation origin, period start and segment time. */
    private fun parsedWindow(manifest: DashManifest): Timeline.Window {
        val period = manifest.getPeriod(0)
        val index = requireNotNull(period.adaptationSets.single().representations.single().index)
        val periodDurationUs = manifest.getPeriodDurationUs(0)
        val first = index.firstSegmentNum
        val last = first + index.getSegmentCount(periodDurationUs) - 1
        val startUs = index.getTimeUs(first)
        val endUs = index.getTimeUs(last) + index.getDurationUs(last, periodDurationUs)
        return Timeline.Window().apply {
            this.manifest = manifest
            presentationStartTimeMs = manifest.availabilityStartTimeMs
            windowStartTimeMs = manifest.availabilityStartTimeMs + period.startMs + startUs / 1_000
            liveConfiguration = MediaItem.LiveConfiguration.Builder().build()
            isSeekable = true
            isDynamic = manifest.dynamic
            durationUs = endUs - startUs
            defaultPositionUs = durationUs - 20_000_000
        }
    }

    private fun segmentAt(manifest: DashManifest, window: Timeline.Window, positionMs: Long): String {
        val period = manifest.getPeriod(0)
        val index = requireNotNull(period.adaptationSets.single().representations.single().index)
        val periodTimeMs = window.windowStartTimeMs + positionMs - manifest.availabilityStartTimeMs - period.startMs
        val segment = index.getSegmentNum(periodTimeMs * 1_000, manifest.getPeriodDurationUs(0))
        return index.getSegmentUrl(segment).resolveUriString("https://example.test/")
    }
}
