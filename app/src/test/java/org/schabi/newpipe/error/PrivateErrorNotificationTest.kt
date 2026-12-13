/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.error

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PrivateErrorNotificationTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    @Before
    fun setup() {
        IncognitoMode.setEnabled(context, false)
        manager.cancelAll()
        manager.createNotificationChannel(
            NotificationChannel(
                context.getString(R.string.error_report_channel_id),
                "Errors",
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }

    @After
    fun cleanup() {
        shadowOf(Looper.getMainLooper()).idle()
        manager.cancelAll()
        IncognitoMode.setEnabled(context, false)
    }

    @Test
    fun privateErrorDoesNotPublishAnAutomaticReportEvenAfterLeavingIncognito() {
        IncognitoMode.setEnabled(context, true)
        ErrorUtil.createNotification(context, error("private fixture"))
        IncognitoMode.setEnabled(context, false)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(manager.activeNotifications.isEmpty())
        assertEquals(
            context.getString(R.string.incognito_error_report_suppressed),
            ShadowToast.getTextOfLatestToast()
        )
    }

    @Test
    fun queuedPublicReportIsRetiredAcrossPrivacyTransitions() {
        ErrorUtil.createNotification(context, error("retired fixture"))
        IncognitoMode.setEnabled(context, true)
        IncognitoMode.setEnabled(context, false)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test
    fun publicReportRemainsAvailableAndPrivateErrorDoesNotReplaceIt() {
        ErrorUtil.createNotification(context, error("public fixture"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, manager.activeNotifications.size)

        IncognitoMode.setEnabled(context, true)
        ErrorUtil.createNotification(context, error("private fixture"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, manager.activeNotifications.size)
        val notification = manager.activeNotifications.single().notification
        val intent = shadowOf(notification.contentIntent).savedIntent

        @Suppress("DEPRECATION")
        val report = intent.getParcelableExtra<ErrorInfo>(ErrorActivity.ERROR_INFO)
        assertEquals("public fixture", report?.request)
    }

    private fun error(request: String) = ErrorInfo(
        arrayOf("fixture stack"),
        UserAction.PLAY_STREAM,
        request,
        null,
        R.string.error_report_notification_title
    )
}
