/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.datasource

import android.app.Application
import androidx.media3.datasource.DataSpec
import java.io.EOFException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class YoutubeRangeRecoveryTest {
    private val spec = DataSpec.Builder().setUri("https://rr1.googlevideo.com/videoplayback?itag=134")
        .setPosition(1000).setLength(500).build()

    @Test
    fun resumesAtFirstUnreadByteOnceAndReportsFurtherTruncation() {
        val recovery = YoutubeRangeRecovery()
        recovery.expect(spec, 500, "500", 0, false)
        val eof = assertThrows(EOFException::class.java) { recovery.checkEnd(300) }
        val next = requireNotNull(recovery.resume(spec, 300, eof))
        assertEquals(1300L, next.position)
        assertEquals(200L, next.length)
        recovery.expect(next, 200, "200", 0, false)
        assertThrows(EOFException::class.java) { recovery.checkEnd(50) }
        assertNull(recovery.resume(next, 50, eof))
        recovery.checkEnd(200)
    }

    @Test
    fun partialReadTimeoutCanResumeOnceButCancellationAndUncertainOffsetsCannot() {
        val recovery = YoutubeRangeRecovery()
        recovery.expect(spec, 500, "500", 0, false)
        val timeout = java.net.SocketTimeoutException("read timed out")
        assertNull(recovery.resume(spec, 0, timeout))
        assertNull(recovery.resume(spec, 200, java.io.InterruptedIOException()))
        assertNull(recovery.resume(spec, 200, java.net.SocketTimeoutException().apply { bytesTransferred = 8 }))
        val remaining = requireNotNull(recovery.resume(spec, 200, timeout))
        assertEquals(1200L, remaining.position)
        assertEquals(300L, remaining.length)
        assertNull(recovery.resume(remaining, 50, timeout))
    }

    @Test
    fun leavesUnconfirmedRangesAndUnrelatedFailuresAlone() {
        val recovery = YoutubeRangeRecovery()
        recovery.expect(spec, 500, "300", 0, false)
        recovery.checkEnd(300)
        assertNull(recovery.resume(spec, 100, EOFException()))
        recovery.expect(spec, 500, "500", 0, true)
        assertNull(recovery.resume(spec, 100, EOFException()))
        recovery.expect(spec, 500, "500", 0, false)
        assertNull(recovery.resume(spec, 0, EOFException()))
        assertNull(recovery.resume(spec, 100, IOException()))
        assertNull(recovery.resume(spec, 500, EOFException()))
    }
}
