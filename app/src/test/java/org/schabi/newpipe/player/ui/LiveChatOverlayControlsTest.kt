package org.schabi.newpipe.player.ui

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 35], application = Application::class)
class LiveChatOverlayControlsTest {
    private fun sidebar(): View {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)
        val inflater = LayoutInflater.from(context)
        val root = inflater.inflate(R.layout.fullscreen_comments_sidebar, null)
        inflater.inflate(R.layout.live_chat_panel, root.findViewById<ViewGroup>(R.id.fullscreenCommentsBody), true)
        return root
    }

    @Test
    fun compactChatLeavesMessagesAndExitVisibleAndRestoresSidecar() {
        val root = sidebar()
        val controls = LiveChatOverlayControls(root)
        val layers = listOf(R.id.fullscreenCommentsBody, R.id.liveChatHeader, R.id.liveChatPanelRoot)
        val buttons = listOf(R.id.liveChatCapture, R.id.liveChatMore)
        controls.setOverlay(true)
        assertEquals(128, root.background.alpha)
        layers.forEach { assertEquals(0, root.findViewById<View>(it).background.alpha) }
        buttons.forEach { assertEquals(View.GONE, root.findViewById<View>(it).visibility) }
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.liveChatOverlaySettings).visibility)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.fullscreenCommentsClose).visibility)
        assertEquals(1f, root.findViewById<View>(R.id.liveChatMessages).alpha)
        controls.setOverlay(false)
        assertEquals(255, root.background.alpha)
        layers.forEach { assertEquals(255, root.findViewById<View>(it).background.alpha) }
        buttons.forEach { assertEquals(View.VISIBLE, root.findViewById<View>(it).visibility) }
        assertEquals(View.GONE, root.findViewById<View>(R.id.liveChatOverlaySettings).visibility)
    }

    @Test
    fun savedSettingsApplyOnlyInOverlayMode() {
        val root = sidebar()
        PreferenceManager.getDefaultSharedPreferences(root.context).edit {
            putBoolean("live_chat_overlay_hide_buttons", false)
            putInt("live_chat_overlay_opacity", 0)
        }
        val controls = LiveChatOverlayControls(root)
        controls.setOverlay(false)
        assertEquals(255, root.background.alpha)
        controls.setOverlay(true)
        assertEquals(0, root.background.alpha)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.liveChatCapture).visibility)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.liveChatMore).visibility)
    }
}
