/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.shandian.giga.service.DownloadProgressSample.Transfer

class DownloadProgressSampleTest {
    @Test
    fun concurrentNotificationsAndPrivacyAreBounded() {
        assertEquals(1, DownloadNotificationPresentation.visibleCount(1, false))
        assertEquals(0, DownloadNotificationPresentation.visibleCount(20, false))
        assertEquals(5, DownloadNotificationPresentation.visibleCount(20, true))
        assertEquals(0, DownloadNotificationPresentation.visibleCount(0, true))
        assertEquals("private", DownloadNotificationPresentation.visibility(null))
        assertEquals("private", DownloadNotificationPresentation.visibility("invalid"))
        assertEquals("secret", DownloadNotificationPresentation.visibility("secret"))
        assertEquals("public", DownloadNotificationPresentation.visibility("public"))
    }

    @Test
    fun estimatedSizesNeverMarkAnActiveMissionComplete() {
        assertNull(DownloadProgressSample.percent(100, null))
        assertNull(DownloadProgressSample.percent(100, 0))
        assertEquals(50, DownloadProgressSample.percent(50, 100))
        assertEquals(99, DownloadProgressSample.percent(Long.MAX_VALUE, 100))
        assertEquals(0, DownloadProgressSample.percent(-1, 100))
    }

    @Test
    fun groupedProgressWeightsBytesAndStaysIndeterminateWhenAnyLengthIsUnknown() {
        fun combined(vararg rows: Transfer) = DownloadProgressSample.combinedPercent(rows.toList())
        assertNull(combined())
        assertNull(combined(Transfer(40, 100), Transfer(1, null)))
        assertNull(combined(Transfer(40, 100), Transfer(0, 0)))
        assertEquals(10, combined(Transfer(200, 100), Transfer(0, 900)))
        assertEquals(50, combined(Transfer(Long.MAX_VALUE, Long.MAX_VALUE), Transfer(0, Long.MAX_VALUE)))
        assertEquals(99, combined(Transfer(100, 100), Transfer(200, 200)))
    }

    @Test
    fun speedRejectsStaleTimeAndResetByteCounts() {
        val previous = DownloadProgressSample(100, 1000)
        assertNull(DownloadProgressSample(99, 2000).speedSince(previous))
        assertNull(DownloadProgressSample(200, 1000).speedSince(previous))
        assertEquals(100.0, checkNotNull(DownloadProgressSample(200, 2000).speedSince(previous)), 0.0)
    }
}
