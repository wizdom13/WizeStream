package org.schabi.newpipe.player.ui

import android.app.Application
import android.view.MotionEvent
import android.widget.Button
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ExpandedControlsScrollViewTest {
    @Test
    fun childTouchesHoldControlsUntilReleaseOrCancellation() {
        val context = RuntimeEnvironment.getApplication()
        val row = ExpandedControlsScrollView(context, null)
        row.addView(Button(context), 200, 100)
        val exact = android.view.View.MeasureSpec.EXACTLY
        row.measure(exact or 200, exact or 100)
        row.layout(0, 0, 200, 100)
        val states = mutableListOf<Boolean>()
        row.onInteractionChanged = Runnable { states.add(row.interacting) }
        for (end in listOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL)) {
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, end)) {
                val event = MotionEvent.obtain(0, 10, action, 5f, 5f, 0)
                row.dispatchTouchEvent(event)
                event.recycle()
            }
        }
        assertEquals(listOf(true, false, true, false), states)
    }

    @Test
    fun onlyExpandedTouchUsesLongerDefault() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val key = context.getString(R.string.player_controls_timeout_key)
        prefs.edit().remove(key).apply()
        assertEquals(2000L, PlayerControlsTimeout.delayMillis(context, prefs, true))
        assertEquals(3000L, PlayerControlsTimeout.delayMillis(context, prefs, true, true))
        assertEquals(7000L, PlayerControlsTimeout.delayMillis(context, prefs, false, true))
        prefs.edit().putString(key, "never").apply()
        assertEquals(-1L, PlayerControlsTimeout.delayMillis(context, prefs, true, true))
        prefs.edit().putString(key, "5").apply()
        assertEquals(5000L, PlayerControlsTimeout.delayMillis(context, prefs, true, true))
        prefs.edit().remove(key).apply()
    }
}
