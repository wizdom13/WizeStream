// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.views

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class PlayerControlTouchTest {
    @Test
    fun childTouchSuspendsHideUntilFullTimeoutAfterReleaseOrCancel() {
        val root = PlaybackDimmingLayout(RuntimeEnvironment.getApplication(), null)
        root.addView(View(root.context).apply { isClickable = true }, 100, 100)
        val exact = View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY)
        root.measure(exact, exact)
        root.layout(0, 0, 100, 100)
        val handler = Handler(Looper.getMainLooper())
        var hides = 0
        val resume = Runnable { handler.postDelayed({ hides++ }, 2000) }
        root.bindTimeout(handler, resume)
        fun touch(action: Int) {
            val event = MotionEvent.obtain(0, 10, action, 5f, 5f, 0)
            root.dispatchTouchEvent(event)
            event.recycle()
        }
        for ((index, end) in listOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL).withIndex()) {
            resume.run()
            touch(MotionEvent.ACTION_DOWN)
            assertTrue(root.isInteracting)
            shadowOf(handler.looper).idleFor(Duration.ofSeconds(4))
            assertEquals(index, hides)
            touch(end)
            assertFalse(root.isInteracting)
            shadowOf(handler.looper).idleFor(Duration.ofMillis(1999))
            assertEquals(index, hides)
            shadowOf(handler.looper).idleFor(Duration.ofMillis(1))
            assertEquals(index + 1, hides)
        }
    }
}
