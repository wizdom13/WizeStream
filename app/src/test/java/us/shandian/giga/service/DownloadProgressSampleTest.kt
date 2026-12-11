/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadProgressSampleTest {
    @Test
    fun estimatedSizesNeverMarkAnActiveMissionComplete() {
        assertNull(DownloadProgressSample.percent(100, null))
        assertNull(DownloadProgressSample.percent(100, 0))
        assertEquals(50, DownloadProgressSample.percent(50, 100))
        assertEquals(99, DownloadProgressSample.percent(Long.MAX_VALUE, 100))
        assertEquals(0, DownloadProgressSample.percent(-1, 100))
    }

    @Test
    fun speedRejectsStaleTimeAndResetByteCounts() {
        val previous = DownloadProgressSample(100, 1000)
        assertNull(DownloadProgressSample(99, 2000).speedSince(previous))
        assertNull(DownloadProgressSample(200, 1000).speedSince(previous))
        assertEquals(100.0, checkNotNull(DownloadProgressSample(200, 2000).speedSince(previous)), 0.0)
    }
}
