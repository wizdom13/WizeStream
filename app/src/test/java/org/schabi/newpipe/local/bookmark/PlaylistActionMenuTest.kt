/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.bookmark

import android.app.Application
import android.view.ContextThemeWrapper
import android.widget.TextView
import androidx.appcompat.R as AppCompatR
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PlaylistActionMenuTest {
    @Test
    fun namesAppearAboveTheUnchangedActions() {
        val host = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        listOf("Local playlist", "Remote playlist " + "long title ".repeat(12)).forEach { name ->
            var clicked = -1
            val dialog = PlaylistActionMenu.builder(host, name)
                .setItems(arrayOf("Play", "Delete")) { _, index -> clicked = index }
                .show()
            try {
                assertEquals(name, dialog.findViewById<TextView>(AppCompatR.id.alertTitle)?.text.toString())
                val list = checkNotNull(dialog.listView)
                assertEquals("Play", list.adapter.getItem(0).toString())
                assertEquals("Delete", list.adapter.getItem(1).toString())
                list.performItemClick(null, 1, list.adapter.getItemId(1))
                assertEquals(1, clicked)
            } finally {
                dialog.dismiss()
            }
        }
    }
}
