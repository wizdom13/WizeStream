/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.gesture

import android.app.Application
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import androidx.preference.PreferenceManager
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.PlayerBinding
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.ui.PopupPlayerUi

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PopupHoldSpeedTest {
    @Test
    fun resizeIsDefaultAndTemporarySpeedEndsOnReleaseCancelAndDetach() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val ui = mock(PopupPlayerUi::class.java)
        val player = mock(Player::class.java)
        `when`(ui.player).thenReturn(player)
        `when`(ui.binding).thenReturn(mock(PlayerBinding::class.java))
        `when`(ui.screenWidth).thenReturn(600)
        `when`(ui.gestureDetector).thenReturn(mock(GestureDetector::class.java))
        `when`(player.context).thenReturn(context)
        `when`(player.playbackSpeed).thenReturn(1.25f)
        val listener = PopupPlayerGestureListener(ui)
        val event = MotionEvent.obtain(0, 1, MotionEvent.ACTION_DOWN, 1f, 1f, 0)
        try {
            listener.onLongPress(event)
            verify(ui).changePopupSize(600)
            prefs.edit().putBoolean(context.getString(R.string.popup_hold_speed_key), true)
                .putString(context.getString(R.string.hold_to_speed_key), "custom")
                .putString(context.getString(R.string.playback_hold_custom_key), "2.75").commit()
            for (action in listOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL)) {
                event.action = MotionEvent.ACTION_DOWN
                listener.onLongPress(event)
                event.action = action
                listener.onTouch(View(context), event)
            }
            event.action = MotionEvent.ACTION_DOWN
            listener.onLongPress(event)
            listener.detach()
            listener.onLongPress(event)
            verify(player, times(3)).setPlaybackSpeedTemporarily(2.75f)
            verify(player, times(3)).restorePlaybackSpeedAfterTemporaryChange(1.25f)
            verify(ui).changePopupSize(600)
        } finally {
            prefs.edit().clear().commit()
            event.recycle()
        }
    }
}
