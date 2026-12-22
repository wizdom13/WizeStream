// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.resolver

import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import java.io.IOException
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class YoutubeVodLoadErrorPolicyTest {
    private val defaults = DefaultLoadErrorHandlingPolicy()
    private val initial = DataSpec.Builder().setUri("https://r1.googlevideo.com/videoplayback").build()
    private val range = initial.subrange(524288)
    private val event = LoadEventInfo(1, initial, initial.uri, emptyMap(), 0, 1, 0)

    @Test
    fun rejectedContinuationGetsOneImmediateRetryBeforeUrlRecovery() {
        for (status in listOf(403, 410)) {
            val error = rejection(status)
            assertEquals(0L, YoutubeVodLoadErrorPolicy.getRetryDelayMsFor(load(error, count = 1)))
            val retry = load(error)
            assertTrue(defaults.getRetryDelayMsFor(retry) > 0)
            assertEquals(C.TIME_UNSET, YoutubeVodLoadErrorPolicy.getRetryDelayMsFor(retry))
        }
    }

    @Test
    fun otherFailuresRetainMedia3Backoff() {
        val other = range.buildUpon().setUri("https://othergooglevideo.com/videoplayback").build()
        val path = range.buildUpon().setUri("https://r1.googlevideo.com/manifest").build()
        listOf(
            load(rejection(403, initial)),
            load(rejection(403, other)),
            load(rejection(403, path)),
            load(rejection(403), type = C.DATA_TYPE_MANIFEST),
            load(rejection(403), type = C.DATA_TYPE_MEDIA_INITIALIZATION),
            load(rejection(429)),
            load(rejection(503)),
            load(SocketTimeoutException())
        ).forEach {
            assertEquals(defaults.getRetryDelayMsFor(it), YoutubeVodLoadErrorPolicy.getRetryDelayMsFor(it))
        }
    }

    private fun load(error: IOException, count: Int = 2, type: Int = C.DATA_TYPE_MEDIA): LoadErrorInfo {
        val data = MediaLoadData(type, C.TRACK_TYPE_VIDEO, null, C.SELECTION_REASON_UNKNOWN, null, 59_000, 64_000)
        return LoadErrorInfo(event, data, error, count)
    }

    private fun rejection(status: Int, spec: DataSpec = range) = HttpDataSource.InvalidResponseCodeException(
        status,
        "Rejected",
        IOException(),
        emptyMap(),
        spec,
        byteArrayOf()
    )
}
