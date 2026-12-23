/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Application
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.info_list.ItemViewMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ScopedListLayoutTest {
    @Test
    fun independentOverridesFallBackToOrientation() {
        val app: Application = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        prefs.edit().putString("list_view_mode_portrait", "grid").putString("list_view_mode_landscape", "grid")
            .putString("playlist_list_layout", "list").putString("for_you_list_layout", "card").apply()
        assertEquals(ItemViewMode.LIST, ScopedListLayout.resolve(app, "playlist_list_layout"))
        assertEquals(ItemViewMode.CARD, ScopedListLayout.resolve(app, "for_you_list_layout"))
        assertEquals(ItemViewMode.GRID, ScopedListLayout.resolve(app, null))
        prefs.edit().putString("playlist_list_layout", "default").apply()
        assertEquals(ItemViewMode.GRID, ScopedListLayout.resolve(app, "playlist_list_layout"))
    }
}
