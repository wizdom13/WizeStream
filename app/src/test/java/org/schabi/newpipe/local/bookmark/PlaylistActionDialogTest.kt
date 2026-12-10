/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.bookmark

import android.widget.TextView
import androidx.appcompat.R as AppCompatR
import androidx.appcompat.view.ContextThemeWrapper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PlaylistActionDialogTest {
    @Test
    fun titleIdentifiesPlaylistWithoutChangingActionIndices() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)
        val actions = arrayOf("Play", "Rename", "Delete")
        for (name in listOf("Local playlist", "Remote playlist with a long title — ".repeat(4))) {
            var selected = -1
            val dialog = PlaylistActionDialog.builder(context, name, actions) { _, which ->
                selected = which
            }.create()
            try {
                dialog.show()
                assertEquals(name, dialog.findViewById<TextView>(AppCompatR.id.alertTitle)?.text.toString())
                val list = checkNotNull(dialog.listView)
                assertEquals(actions.size, list.adapter.count)
                assertEquals(actions[1], list.adapter.getItem(1))
                list.performItemClick(null, 1, list.adapter.getItemId(1))
                assertEquals(1, selected)
            } finally {
                dialog.dismiss()
            }
        }
    }
}
