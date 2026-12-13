/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.stations

import android.app.Activity
import android.content.DialogInterface
import android.os.Looper
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StationBulkSelectionDialogTest {
    @Test
    fun selectsFilteredSnapshotAndOnlyConfirmsExplicitly() {
        val activity = Robolectric.buildActivity(Activity::class.java)
        activity.get().setTheme(R.style.LightTheme)
        activity.setup().visible()
        var confirmed: BooleanArray? = null
        val dialog = StationBulkSelectionDialog.create(activity.get(), arrayOf("A", "B", "C"), 1, true) { confirmed = it }
        try {
            dialog.show()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(dialog.listView.isItemChecked(1))
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick()
            assertNull(confirmed)
            assertTrue((0..2).all { dialog.listView.isItemChecked(it) })
            dialog.listView.performItemClick(null, 1, 1)
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertArrayEquals(booleanArrayOf(true, false, true), confirmed)
        } finally {
            dialog.dismiss()
            activity.pause().stop().destroy()
        }
    }
}
