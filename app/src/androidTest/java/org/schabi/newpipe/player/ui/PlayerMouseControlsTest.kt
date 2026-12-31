/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.databinding.PlayerBinding

class PlayerMouseControlsTest {
    @Test
    fun expandedControlsKeepMouseClicksAcrossWindowSizesAndHorizontalScroll() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            lateinit var host: FrameLayout
            lateinit var controls: ExpandedControlsScrollView
            lateinit var buttons: List<View>
            val clicks = mutableListOf<Int>()
            scenario.onActivity { activity ->
                val context = PlayerUiTheme.createContext(activity.applicationContext)
                val binding = PlayerBinding.inflate(LayoutInflater.from(context))
                controls = binding.secondaryControls
                (controls.parent as ViewGroup).removeView(controls)
                controls.visibility = View.VISIBLE
                buttons = listOf(binding.projectionButton, binding.captionTextView, binding.share, binding.touchLockButton)
                buttons.forEach { button ->
                    button.visibility = View.VISIBLE
                    button.setOnClickListener { clicks.add(it.id) }
                }
                PlayerTooltips.disable(controls)
                host = object : FrameLayout(activity) {
                    override fun onInterceptTouchEvent(event: MotionEvent) = event.actionMasked == MotionEvent.ACTION_MOVE
                }
                host.addView(controls)
                activity.setContentView(host)
            }
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            for (width in listOf(900, 320, 720)) {
                for (button in buttons) {
                    for ((horizontal, vertical) in listOf(0.5f to 0.5f, 0.05f to 0.5f, 0.95f to 0.5f, 0.5f to 0.05f, 0.5f to 0.95f)) {
                        scenario.onActivity { activity ->
                            val pixels = (width * activity.resources.displayMetrics.density).toInt()
                            host.measure(View.MeasureSpec.makeMeasureSpec(pixels, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
                            host.layout(0, 0, pixels, host.measuredHeight)
                            val bounds = Rect()
                            button.getDrawingRect(bounds)
                            host.offsetDescendantRectToMyCoords(button, bounds)
                            controls.scrollBy(bounds.centerX() - pixels / 2, 0)
                            button.getDrawingRect(bounds)
                            host.offsetDescendantRectToMyCoords(button, bounds)
                            val x = bounds.left + bounds.width() * horizontal
                            val y = bounds.top + bounds.height() * vertical
                            assertTrue(x > 0 && x < pixels)
                            val now = SystemClock.uptimeMillis()
                            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP)) {
                                val event = MotionEvent.obtain(now, now, action, x, y, 0)
                                event.source = InputDevice.SOURCE_MOUSE
                                host.dispatchTouchEvent(event)
                                event.recycle()
                            }
                            assertFalse(controls.interacting)
                        }
                        instrumentation.waitForIdleSync()
                        assertEquals(listOf(button.id), clicks)
                        clicks.clear()
                    }
                }
            }
        }
    }
}
