/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Application
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.ContextThemeWrapper
import android.view.InputDevice
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.databinding.PlayerBinding

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
class PlayerHoverFeedbackTest {
    private val themes = listOf(R.style.BlackTheme, R.style.DarkTheme, R.style.MonochromeTheme)

    private fun mouse(view: View, action: Int) {
        val event = MotionEvent.obtain(0, 1, action, 20f, 20f, 0)
        try {
            event.source = InputDevice.SOURCE_MOUSE
            view.dispatchGenericMotionEvent(event)
        } finally {
            event.recycle()
        }
    }

    @Test
    fun pointerOverVideoDoesNotTintSurfaceOrBlockPressAndFocus() {
        for (theme in themes) {
            val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), theme)
            val host = FragmentVideoDetailBinding.inflate(LayoutInflater.from(context)).detailThumbnailRootLayout
            host.layout(0, 0, 800, 400)
            mouse(host, MotionEvent.ACTION_HOVER_ENTER)
            mouse(host, MotionEvent.ACTION_HOVER_MOVE)
            assertTrue(host.isHovered)
            assertEquals(0, Color.alpha((host.foreground.current as ColorDrawable).color))
            host.isPressed = true
            assertTrue(host.foreground.current is RippleDrawable)
            host.isPressed = false
            mouse(host, MotionEvent.ACTION_HOVER_EXIT)
            assertFalse(host.isHovered)
            host.foreground.state = intArrayOf(android.R.attr.state_enabled, android.R.attr.state_focused)
            assertTrue(host.foreground.current.current is GradientDrawable)
        }
    }

    @Test
    @Config(qualifiers = "w1000dp-h600dp-land")
    fun widePlayerShowsOnlyAnOutlineWhenMouseAndKeyboardFocusOverlap() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.BlackTheme)
        val inflater = LayoutInflater.from(context)
        val details = FragmentVideoDetailBinding.inflate(inflater)
        val player = PlayerBinding.inflate(inflater, details.playerPlaceholder, true)
        val focusedHover = intArrayOf(android.R.attr.state_enabled, android.R.attr.state_focused, android.R.attr.state_hovered)
        for (feedback in listOf(details.detailThumbnailRootLayout.foreground, player.playPauseButton.background, player.qualityTextView.background)) {
            feedback.state = focusedHover
            val outline = feedback.current.current as GradientDrawable
            assertEquals(0, Color.alpha(outline.color?.defaultColor ?: Color.TRANSPARENT))
        }
    }

    @Test
    fun playerOnlyHoverIsSubtleAndRestoresNativeControlsOnExit() {
        for (theme in themes) {
            val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), theme)
            val player = PlayerBinding.inflate(LayoutInflater.from(context))
            PlayerTooltips.disable(player.root)
            for (button in listOf<View>(player.playPauseButton, player.qualityTextView)) {
                button.isClickable = true
                button.layout(0, 0, 48, 48)
                mouse(button, MotionEvent.ACTION_HOVER_ENTER)
                mouse(button, MotionEvent.ACTION_HOVER_MOVE)
                assertTrue(button.isHovered)
                val hovered = button.background.current as GradientDrawable
                assertTrue(Color.alpha(requireNotNull(hovered.color).defaultColor) in 1..20)
                button.isPressed = true
                assertTrue(button.background.current is RippleDrawable)
                button.isPressed = false
                mouse(button, MotionEvent.ACTION_HOVER_EXIT)
                assertFalse(button.isHovered)
                assertTrue(button.background.current is RippleDrawable)
                button.background.state = intArrayOf(android.R.attr.state_enabled, android.R.attr.state_focused)
                assertTrue(button.background.current is RippleDrawable)
            }
        }
    }
}
