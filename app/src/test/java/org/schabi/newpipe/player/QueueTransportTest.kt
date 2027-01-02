/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.app.Application
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.media3.common.Player as MediaPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.ActivityPlayerQueueControlBinding

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class QueueTransportTest {
    @Test
    fun queueActionsKeepContrastAndExposeModesInBothLayouts() {
        val app = RuntimeEnvironment.getApplication()
        for (orientation in listOf(Configuration.ORIENTATION_PORTRAIT, Configuration.ORIENTATION_LANDSCAPE)) {
            val config = Configuration(app.resources.configuration).apply { this.orientation = orientation }
            for (style in listOf(R.style.LightTheme, R.style.DarkTheme, R.style.BlackTheme)) {
                val context = ContextThemeWrapper(app.createConfigurationContext(config), style)
                val controls = ActivityPlayerQueueControlBinding.inflate(LayoutInflater.from(context)).playbackControls
                val density = context.resources.displayMetrics.density
                val width = (if (orientation == Configuration.ORIENTATION_LANDSCAPE) 200 else 320) * density
                controls.root.measure(View.MeasureSpec.makeMeasureSpec(width.toInt(), View.MeasureSpec.EXACTLY), 0)
                controls.root.layout(0, 0, controls.root.measuredWidth, controls.root.measuredHeight)
                val buttons = listOf(
                    controls.controlBackward,
                    controls.controlForward,
                    controls.controlFastRewind,
                    controls.controlFastForward,
                    controls.controlRepeat,
                    controls.controlShuffle,
                    controls.controlPlayPause
                )
                buttons.forEach {
                    assertTrue(it.width >= (48 * density).toInt() && it.height >= (48 * density).toInt())
                    assertTrue(!it.contentDescription.isNullOrBlank())
                }
                val gaps = listOf(
                    controls.controlBackward.left - controls.controlRepeat.right,
                    controls.controlForward.left - controls.controlBackward.right,
                    controls.controlShuffle.left - controls.controlForward.right
                )
                val expectedGap = if (orientation == Configuration.ORIENTATION_PORTRAIT) 8 else 2
                assertTrue(gaps.all { kotlin.math.abs(it - expectedGap * density) <= 1 })
                assertEquals(0, controls.controlRepeat.left)
                assertEquals(controls.orderRow.width, controls.controlShuffle.right)
                assertEquals(0, controls.controlFastRewind.left)
                assertEquals(controls.seekRow.width, controls.controlFastForward.right)
                assertTrue(controls.controlPlayPause.width > controls.controlFastRewind.width)
                assertTrue(kotlin.math.abs(controls.controlFastRewind.width - controls.controlRepeat.width) <= gaps.first() / 2 + 1)
                assertTrue(buttons.all { it.isFocusable && it.isClickable })
                QueueTransport.updatePlayback(controls, Player.STATE_BUFFERING)
                assertFalse(controls.controlPlayPause.isEnabled)
                assertEquals(View.VISIBLE, controls.controlProgressBar.visibility)
                QueueTransport.updatePlayback(controls, Player.STATE_PLAYING)
                assertTrue(controls.controlPlayPause.isEnabled)
                assertEquals(context.getString(R.string.pause), controls.controlPlayPause.contentDescription)
                for (selected in listOf(true, false)) {
                    val mode = if (selected) MediaPlayer.REPEAT_MODE_ONE else MediaPlayer.REPEAT_MODE_OFF
                    QueueTransport.updateModes(controls, mode, selected)
                    assertEquals(selected, controls.controlRepeat.isActivated)
                    assertEquals(selected, controls.controlShuffle.isActivated)
                    assertEquals(context.getString(if (selected) R.string.on else R.string.off), ViewCompat.getStateDescription(controls.controlShuffle))
                    for (button in listOf(controls.controlPlayPause, controls.controlRepeat, controls.controlShuffle)) {
                        val icon = requireNotNull(button.iconTint).getColorForState(button.drawableState, 0)
                        val fill = requireNotNull(button.backgroundTintList).getColorForState(button.drawableState, 0)
                        assertTrue(ColorUtils.calculateContrast(icon, fill) >= 3.0)
                    }
                }
            }
        }
    }
}
