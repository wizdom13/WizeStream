// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.fragments.list.search

import android.app.Application
import android.view.View
import android.view.Window
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.player.AppPlaybackMute
import org.schabi.newpipe.player.ui.AppMuteToolbar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h800dp-port-mdpi")
class SearchToolbarActionsTest {
    @Test
    fun narrowWindowsUseOverflowExceptOnTv() {
        assertTrue(SearchToolbarActions.useOverflow(320, false))
        assertTrue(SearchToolbarActions.useOverflow(599, false))
        assertFalse(SearchToolbarActions.useOverflow(600, false))
        assertFalse(SearchToolbarActions.useOverflow(360, true))
    }

    @Test
    @Config(qualifiers = "w800dp-h1024dp-port-mdpi")
    fun narrowToolbarOnWideScreenUsesOverflowAndKeepsClearTarget() {
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = host.get()
        activity.setTheme(R.style.LightTheme)
        host.setup()
        try {
            activity.setContentView(R.layout.toolbar_layout)
            val toolbar = requireNotNull(activity.findViewById<Toolbar>(R.id.toolbar))
            val field = toolbar.findViewById<View>(R.id.toolbar_search_container)
            field.visibility = View.VISIBLE
            toolbar.setNavigationIcon(R.drawable.ic_close)
            fun resize(width: Int) {
                toolbar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(56, View.MeasureSpec.EXACTLY))
                toolbar.layout(0, 0, width, 56)
            }
            resize(320)
            assertTrue(SearchToolbarActions.useOverflow(field, false))
            assertFalse(SearchToolbarActions.useOverflow(field, true))
            val input = field.findViewById<EditText>(R.id.toolbar_search_edit_text)
            assertTrue(input.width - input.paddingStart - input.paddingEnd >= 180)
            assertEquals(48, field.findViewById<View>(R.id.toolbar_search_clear).width)
            assertEquals(20, field.findViewById<View>(R.id.toolbar_search_clear_icon).width)
            resize(800)
            assertFalse(SearchToolbarActions.useOverflow(field, false))
        } finally {
            host.pause().stop().destroy()
        }
    }

    @Test
    fun compactMenuKeepsActionsAccessibleAndRestoresMuteAfterSearch() {
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = host.get()
        activity.setTheme(R.style.LightTheme)
        host.setup()
        try {
            activity.setContentView(R.layout.toolbar_layout)
            val toolbar = requireNotNull(activity.findViewById<Toolbar>(R.id.toolbar))
            val field = toolbar.findViewById<View>(R.id.toolbar_search_container)
            field.visibility = View.VISIBLE
            val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
            val voice = VoiceSearchController(Fragment()) {}
            voice.inOverflow = true
            voice.bind(field)
            AppMuteToolbar.install(activity)
            val menu = toolbar.menu
            var filterClicks = 0
            SearchToolbarActions.addToOverflow(menu, true, { filterClicks++ }, voice)
            fun prepare() {
                activity.onPreparePanel(Window.FEATURE_OPTIONS_PANEL, null, menu)
                toolbar.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(56, View.MeasureSpec.EXACTLY))
                toolbar.layout(0, 0, 360, 56)
            }
            prepare()
            assertEquals(View.GONE, field.findViewById<View>(R.id.toolbar_search_voice).visibility)
            assertTrue(menu.findItem(R.id.toolbar_search_voice).isVisible)
            assertTrue(menu.performIdentifierAction(R.id.toolbar_search_filter, 0))
            assertEquals(1, filterClicks)
            assertNull(toolbar.findViewById<View>(R.id.action_app_mute))
            assertTrue(menu.performIdentifierAction(R.id.action_app_mute, 0))
            assertTrue(AppPlaybackMute.enabled(prefs))
            val input = field.findViewById<EditText>(R.id.toolbar_search_edit_text)
            val before = input.width
            assertTrue(before > 180)
            input.requestFocus()
            input.setText("a long query to edit")
            prepare()
            assertEquals(before, input.width)
            assertEquals(activity.getString(R.string.unmute_app), menu.findItem(R.id.action_app_mute).title)

            prefs.edit().putBoolean(activity.getString(R.string.show_voice_search_button_key), false).commit()
            menu.clear()
            SearchToolbarActions.addToOverflow(menu, false, {}, voice)
            prepare()
            assertNull(menu.findItem(R.id.toolbar_search_filter))
            assertFalse(menu.findItem(R.id.toolbar_search_voice).isVisible)
            assertNull(toolbar.findViewById<View>(R.id.action_app_mute))
            voice.unbind()
            field.visibility = View.GONE
            menu.clear()
            prepare()
            assertNotNull(toolbar.findViewById<View>(R.id.action_app_mute))
        } finally {
            host.pause().stop().destroy()
        }
    }
}
