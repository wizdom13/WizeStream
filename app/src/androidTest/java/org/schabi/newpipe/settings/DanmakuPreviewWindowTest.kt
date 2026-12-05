/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.SeekBar
import androidx.appcompat.app.AlertDialog
import androidx.core.view.children
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.about.AboutActivity

@RunWith(AndroidJUnit4::class)
class DanmakuPreviewWindowTest {
    @Test
    fun shortDialogWindowKeepsControlsReachableWithoutMovingActionButtons() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            var openedDialog: AlertDialog? = null
            try {
                scenario.onActivity { activity ->
                    val dialog = VisualDanmakuPreviewDialog.create(activity)
                    openedDialog = dialog
                    dialog.show()
                    val height = (300 * activity.resources.displayMetrics.density).toInt()
                    dialog.window!!.setLayout(WindowManager.LayoutParams.MATCH_PARENT, height)
                }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                scenario.onActivity { activity ->
                    val dialog = requireNotNull(openedDialog)
                    val scroll = views(dialog.window!!.decorView).filterIsInstance<ScrollView>()
                        .single { views(it).filterIsInstance<SeekBar>().count() == 4 }
                    assertTrue("Preview must scroll in a short window", scroll.canScrollVertically(1))
                    scroll.scrollTo(0, Int.MAX_VALUE)
                    assertTrue(scroll.scrollY > 0)
                    val last = views(scroll).filterIsInstance<SeekBar>().last()
                    assertEquals(activity.getString(R.string.danmaku_duration_title), last.contentDescription.toString())
                    assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isShown)
                    assertTrue(dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isShown)
                }
            } finally {
                scenario.onActivity { openedDialog?.dismiss() }
            }
        }
    }

    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) view.children.forEach { yieldAll(views(it)) }
    }
}
