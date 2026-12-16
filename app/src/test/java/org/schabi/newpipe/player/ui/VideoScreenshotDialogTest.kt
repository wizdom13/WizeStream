/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class VideoScreenshotDialogTest {
    @Test
    fun directActionsLaunchOnlyTheRequiredDestinationPickerWithoutAPreviewWindow() {
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = host.get().apply { setTheme(R.style.DarkTheme) }
        host.setup().visible()
        val manager = activity.supportFragmentManager
        val previous = IncognitoMode.isEnabled(activity)
        try {
            IncognitoMode.setEnabled(activity, false)
            for (action in listOf("save", "share")) {
                show(activity, action)
                val capture = manager.fragments.filterIsInstance<VideoScreenshotDialog>().single()
                assertFalse(capture.getShowsDialog())
                assertNull(capture.dialog)

                val request = shadowOf(activity).nextStartedActivityForResult
                assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
                assertEquals("image/png", request.intent.type)
                activity.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_CANCELED, null)
                shadowOf(Looper.getMainLooper()).idle()
                manager.executePendingTransactions()
                assertTrue(manager.fragments.none { it is VideoScreenshotDialog })
            }
        } finally {
            IncognitoMode.setEnabled(activity, previous)
            host.pause().stop().destroy()
        }
    }

    @Test
    fun explicitPreviewStillShowsItsSaveAndShareControls() {
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = host.get().apply { setTheme(R.style.DarkTheme) }
        host.setup().visible()
        val previous = IncognitoMode.isEnabled(activity)
        try {
            IncognitoMode.setEnabled(activity, false)
            show(activity, "preview")
            val capture = activity.supportFragmentManager.fragments.filterIsInstance<VideoScreenshotDialog>().single()
            assertTrue(capture.getShowsDialog())
            assertTrue(capture.requireDialog().isShowing)
            capture.dismissNow()
        } finally {
            IncognitoMode.setEnabled(activity, previous)
            host.pause().stop().destroy()
        }
    }

    private fun show(activity: AppCompatActivity, action: String) {
        VideoScreenshotDialog.show(
            activity.supportFragmentManager,
            Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888),
            VideoScreenshotOptions(jpeg = false, captions = false, ask = true, action = action),
            IncognitoMode.capturePublicSession(activity),
            ProfileManager.getActiveProfileId(activity)
        )
    }
}
