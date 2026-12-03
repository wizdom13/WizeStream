/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import android.app.Application
import android.os.Bundle
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.work.workDataOf
import com.google.android.material.checkbox.MaterialCheckBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HistoryImportPreviewDialogTest {
    @Test
    fun restoredConflictChoiceKeepsTheCapturedProfileAndShowsTheActualAddCount() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get().apply { setTheme(R.style.DarkTheme) }
        controller.setup()
        try {
            var result: Bundle? = null
            activity.supportFragmentManager.setFragmentResultListener(HistoryImportPreviewDialog.RESULT, activity) { _, value -> result = value }
            var fragment = HistoryImportPreviewDialog.create(
                workDataOf(
                    "preview" to "token", "profile" to "captured-profile", "profileName" to "Captured profile",
                    "new" to 2, "duplicates" to 3, "conflicts" to 2, "excluded" to 4, "unknown" to 5,
                    "addable" to 3, "withoutConflicts" to 2
                )
            )
            fragment.showNow(activity.supportFragmentManager, HistoryImportPreviewDialog.TAG)
            var dialog = fragment.requireDialog() as AlertDialog
            assertEquals(activity.getString(R.string.history_import_apply, 3), dialog.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
            dialog.findViewById<MaterialCheckBox>(android.R.id.checkbox)!!.isChecked = true
            assertEquals(activity.getString(R.string.history_import_apply, 2), dialog.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
            val saved = activity.supportFragmentManager.saveFragmentInstanceState(fragment)
            val arguments = Bundle(fragment.requireArguments())
            fragment.dismissNow()
            assertEquals(null, result)
            fragment = HistoryImportPreviewDialog().apply {
                this.arguments = arguments
                setInitialSavedState(saved)
            }
            fragment.showNow(activity.supportFragmentManager, HistoryImportPreviewDialog.TAG)
            dialog = fragment.requireDialog() as AlertDialog
            assertTrue(dialog.findViewById<MaterialCheckBox>(android.R.id.checkbox)!!.isChecked)
            assertEquals(activity.getString(R.string.history_import_apply, 2), dialog.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(result!!.getBoolean("confirmed"))
            assertTrue(result!!.getBoolean("omitConflicts"))
            assertEquals("captured-profile", result!!.getString("profile"))
            assertEquals("token", result!!.getString("preview"))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun cancellingNeverConfirmsTheImport() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get().apply { setTheme(R.style.DarkTheme) }
        controller.setup()
        try {
            var result: Bundle? = null
            activity.supportFragmentManager.setFragmentResultListener(HistoryImportPreviewDialog.RESULT, activity) { _, value -> result = value }
            val fragment = HistoryImportPreviewDialog.create(workDataOf("preview" to "token", "profile" to "target", "profileName" to "Target"))
            fragment.showNow(activity.supportFragmentManager, HistoryImportPreviewDialog.TAG)
            val dialog = fragment.requireDialog() as AlertDialog
            assertFalse(dialog.findViewById<MaterialCheckBox>(android.R.id.checkbox)!!.isEnabled)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(result!!.getBoolean("confirmed"))
            assertEquals("token", result!!.getString("preview"))
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
