/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.service

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.schabi.newpipe.download.DownloadActivity

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 29], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class DownloadProgressNotificationsTest {
    @Test
    fun missingLauncherBitmapDoesNotPreventForegroundNotificationStartup() {
        withNotification(null) { notification ->
            assertNull(notification.getLargeIcon())
        }
    }

    @Test
    fun availableLauncherBitmapRemainsSupported() {
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        try {
            withNotification(bitmap) { notification ->
                assertNotNull(notification.getLargeIcon())
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun withNotification(icon: Bitmap?, verify: (android.app.Notification) -> Unit) {
        val context = RuntimeEnvironment.getApplication()
        val manager = mock(DownloadManager::class.java)
        `when`(manager.pendingMissionsSnapshot).thenReturn(emptyList())
        val openDownloads = PendingIntent.getActivity(
            context,
            0,
            Intent(context, DownloadActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val progress = DownloadProgressNotifications(context, manager, openDownloads, icon, 1000)
        try {
            val notification = progress.start()
            assertEquals(android.R.drawable.stat_sys_download, notification.smallIcon.resId)
            assertEquals(openDownloads, notification.contentIntent)
            verify(notification)
        } finally {
            progress.stop()
            openDownloads.cancel()
        }
    }
}
