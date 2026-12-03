/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import android.app.Application
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SelectiveSettingsDialogTest {
    private lateinit var controller: ActivityController<AppCompatActivity>
    private lateinit var activity: AppCompatActivity

    @Before
    fun setUp() {
        controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        activity = controller.get().apply { setTheme(R.style.DarkTheme) }
        controller.setup()
    }

    @After
    fun tearDown() {
        controller.pause().stop().destroy()
    }

    @Test
    fun bulkActionsKeepVisibleChecksAndRestoredSelectionAligned() {
        var fragment = show()
        var dialog = fragment.requireDialog() as AlertDialog
        val count = SelectiveSettingsTransfer.allowedIds(activity).size
        assertTrue(count > 1)
        assertSelection(dialog, emptySet())

        dialog.findViewById<View>(R.id.selective_settings_select_all)!!.performClick()
        assertSelection(dialog, (0 until count).toSet())
        dialog.findViewById<View>(R.id.selective_settings_invert)!!.performClick()
        assertSelection(dialog, emptySet())

        // An ordinary list click must update the same selection that bulk actions save.
        dialog.listView.performItemClick(null, 0, dialog.listView.adapter.getItemId(0))
        assertSelection(dialog, setOf(0))
        dialog.findViewById<View>(R.id.selective_settings_invert)!!.performClick()
        assertSelection(dialog, (1 until count).toSet())

        val state = activity.supportFragmentManager.saveFragmentInstanceState(fragment)
        assertNotNull(state)
        fragment.dismissNow()
        fragment = SelectiveSettingsDialog().apply { setInitialSavedState(state) }
        fragment.showNow(activity.supportFragmentManager, SelectiveSettingsDialog.TAG)
        dialog = fragment.requireDialog() as AlertDialog
        assertSelection(dialog, (1 until count).toSet())
        dialog.findViewById<View>(R.id.selective_settings_invert)!!.performClick()
        assertSelection(dialog, setOf(0))
    }

    @Test
    fun emptyBulkSelectionCannotLaunchAnExport() {
        val dialog = show().requireDialog() as AlertDialog
        dialog.findViewById<View>(R.id.selective_settings_select_all)!!.performClick()
        dialog.findViewById<View>(R.id.selective_settings_invert)!!.performClick()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        assertNull(shadowOf(activity).nextStartedActivityForResult)
        assertTrue(dialog.isShowing)
    }

    @Test
    fun selectAllStillRequiresConfirmationAndResetPreservesPrivateSettings() {
        val preferences = PreferenceManager.getDefaultSharedPreferences(activity)
        val comments = activity.getString(R.string.show_comments_key)
        preferences.edit().putBoolean(comments, false).putString("device_sync_secret_key", "private").commit()
        val dialog = show().requireDialog() as AlertDialog
        dialog.findViewById<View>(R.id.selective_settings_select_all)!!.performClick()
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        assertFalse(preferences.getBoolean(comments, true))
        val confirmation = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(confirmation !== dialog)
        confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(preferences.contains(comments))
        assertEquals("private", preferences.getString("device_sync_secret_key", null))
    }

    private fun show() = SelectiveSettingsDialog().also {
        it.showNow(activity.supportFragmentManager, SelectiveSettingsDialog.TAG)
    }

    private fun assertSelection(dialog: AlertDialog, expected: Set<Int>) {
        val total = dialog.listView.count
        val actual = (0 until total).filter { dialog.listView.isItemChecked(it) }.toSet()
        assertEquals(expected, actual)
        assertEquals(
            activity.getString(R.string.selective_settings_selection_count, expected.size, total),
            dialog.findViewById<TextView>(R.id.selective_settings_selection_count)!!.text.toString()
        )
    }
}
