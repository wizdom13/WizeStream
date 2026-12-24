/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PlayerWindowTest {
    @Test
    fun serviceInflatedViewUsesItsCurrentDesktopWindowAndDismissesOnDetach() {
        Robolectric.buildActivity(Activity::class.java).setup().visible().use { controller ->
            val activity = controller.get()
            shadowOf(activity).setInMultiWindowMode(true)
            val parent = FrameLayout(activity)
            val button = Button(ContextThemeWrapper(activity.applicationContext, R.style.BlackTheme))
            parent.addView(button)
            activity.setContentView(parent)
            assertSame(activity, AnchoredPlaybackDialog.host(button))
            assertTrue(AnchoredPlaybackDialog.desktopWindow(button))
            val dialog = AlertDialog.Builder(PlayerPopupMenu.dialogContext(button)).setTitle("360").create()
            var dismissed = 0
            assertTrue(AnchoredPlaybackDialog.show(button, dialog) { dismissed++ })
            assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION, dialog.window!!.attributes.type)
            parent.removeView(button)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(dialog.isShowing)
            assertEquals(1, dismissed)
            assertFalse(AnchoredPlaybackDialog.show(button, dialog))
        }
    }

    @Test
    fun rejectedDesktopWindowRetriesWithTheCurrentParentToken() {
        Robolectric.buildActivity(Activity::class.java).setup().visible().use { controller ->
            val activity = controller.get()
            shadowOf(activity).setInMultiWindowMode(true)
            val anchor = Button(ContextThemeWrapper(activity.applicationContext, R.style.LightTheme))
            activity.setContentView(anchor)
            val attempts = mutableListOf<Int>()
            val dialog = object : AlertDialog(PlayerPopupMenu.dialogContext(anchor)) {
                override fun show() {
                    attempts += window!!.attributes.type
                    if (attempts.size == 1) throw WindowManager.BadTokenException()
                    super.show()
                }
            }
            assertTrue(AnchoredPlaybackDialog.show(anchor, dialog))
            assertEquals(
                listOf(WindowManager.LayoutParams.TYPE_APPLICATION, WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG),
                attempts
            )
            assertSame(anchor.windowToken, dialog.window!!.attributes.token)
            dialog.dismiss()
        }
    }
}
