/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.util

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.RectF
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.PopupMenu
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.textfield.TextInputEditText
import com.nononsenseapps.filepicker.AbstractFilePickerActivity
import com.nononsenseapps.filepicker.AbstractFilePickerFragment
import com.nononsenseapps.filepicker.R as FilePickerR
import com.nononsenseapps.filepicker.Utils
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.streams.io.StoredFileHelper

@RunWith(AndroidJUnit4::class)
class FilePickerCompatibilityTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun legacyDirectorySelectionReturnsAnInternalPathWithoutSharingStorage() {
        grantLegacyStoragePermission()
        val directory = File(context.getExternalFilesDir(null), "picker space #é").apply {
            assertTrue(isDirectory || mkdirs())
        }
        val intent = folderIntent(directory, allowCreateDir = false)
        try {
            ActivityScenario.launchActivityForResult<FilePickerActivityHelper>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    val fragment = activity.supportFragmentManager.fragments
                        .filterIsInstance<FilePickerActivityHelper.CustomFilePickerFragment>().single()
                    fragment.onClickOk(View(activity))
                }
                val result = scenario.result
                assertEquals(Activity.RESULT_OK, result.resultCode)
                val uri = requireNotNull(result.resultData.data)
                assertTrue(FilePickerActivityHelper.isOwnFileUri(context, uri))
                assertEquals(directory.canonicalFile, Utils.getFileForUri(uri))
                assertFalse(FilePickerActivityHelper.isOwnFileUri(context, uri.buildUpon().authority("${context.packageName}.provider.other").build()))
                assertFalse(uri.scheme == "file" || uri.scheme == "content")
            }
            try {
                FileProvider.getUriForFile(context, "${context.packageName}.provider", directory)
                fail("The update provider must not expose the selected directory")
            } catch (_: IllegalArgumentException) {
                // External storage remains outside the update provider's configured roots.
            }
        } finally {
            directory.delete()
        }
    }

    @Test
    fun materialNewFolderPreservesValidationCancelAndExistingDirectories() {
        grantLegacyStoragePermission()
        val directory = newTestDirectory()
        val created = File(directory, "Folder #é")
        val existing = File(directory, "Already here").apply { assertTrue(mkdir()) }
        val sentinel = File(existing, "keep.txt").apply { writeText("preserved") }
        try {
            ActivityScenario.launchActivityForResult<FilePickerActivityHelper>(folderIntent(directory)).use { scenario ->
                scenario.onActivity { activity ->
                    val dialog = openNewFolder(activity)
                    val input = folderInput(dialog)
                    val confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                    assertFalse(confirm.isEnabled)
                    for (invalid in listOf("", ".", "..", "parent/child")) {
                        input.setText(invalid)
                        assertFalse("Invalid folder name: $invalid", confirm.isEnabled)
                    }
                    for (valid in listOf(" ", " leading and trailing ", "Cancelled #é")) {
                        input.setText(valid)
                        assertTrue("Valid folder name: $valid", confirm.isEnabled)
                    }
                    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
                    assertFalse(dialog.isShowing)
                    assertFalse(File(directory, "Cancelled #é").exists())
                }
                scenario.onActivity { activity ->
                    val dialog = openNewFolder(activity)
                    folderInput(dialog).setText(existing.name)
                    assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                    assertFalse(dialog.isShowing)
                    assertEquals("preserved", sentinel.readText())
                }
                scenario.onActivity { activity ->
                    val dialog = openNewFolder(activity)
                    folderInput(dialog).setText(created.name)
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                    assertFalse(dialog.isShowing)
                    assertTrue(created.isDirectory)
                    picker(activity).onClickOk(View(activity))
                }
                assertSelectedDirectory(scenario, created)
                assertFalse(File(existing, created.name).exists())
                assertEquals("preserved", sentinel.readText())
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun materialNewFolderSurvivesPickerRecreationAndBackNavigation() {
        grantLegacyStoragePermission()
        val directory = newTestDirectory()
        val created = File(directory, "Restored #é")
        try {
            ActivityScenario.launchActivityForResult<FilePickerActivityHelper>(folderIntent(directory)).use { scenario ->
                scenario.onActivity { activity ->
                    folderInput(openNewFolder(activity)).setText(created.name)
                }
                scenario.recreate()
                scenario.onActivity { activity ->
                    val fragment = picker(activity).childFragmentManager.fragments.filterIsInstance<MaterialNewFolderDialog>().single()
                    val dialog = fragment.requireDialog() as AlertDialog
                    assertEquals(created.name, folderInput(dialog).text.toString())
                    assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                    assertFalse(dialog.isShowing)
                    assertTrue(created.isDirectory)
                }
                waitForCurrentDirectory(scenario, created)
                scenario.onActivity { activity -> activity.onBackPressed() }
                waitForCurrentDirectory(scenario, directory)
                scenario.onActivity { activity -> picker(activity).onClickOk(View(activity)) }
                assertSelectedDirectory(scenario, directory)
                assertEquals(listOf(created.name), directory.list()!!.toList())
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun legacyFilePickerLayoutInflatesWithBothAppThemes() {
        listOf(R.style.FilePickerThemeLight, R.style.FilePickerThemeDark).forEach { theme ->
            val themedContext = ContextThemeWrapper(context, theme)
            val layout = LayoutInflater.from(themedContext)
                .inflate(FilePickerR.layout.nnf_fragment_filepicker, null, false)

            assertNotNull(layout.findViewById(FilePickerR.id.nnf_current_dir))
        }
    }

    @Test
    fun systemExportPickerIgnoresLegacyStoragePreference() {
        val intent = StoredFileHelper.getNewSystemPicker(
            context,
            "WizeStreamData.zip",
            "application/zip",
            null
        )

        assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
        assertEquals("application/zip", intent.type)
        assertEquals("WizeStreamData.zip", intent.getStringExtra(Intent.EXTRA_TITLE))
        assertNull(intent.component)
    }

    @Test
    fun systemImportPickerIgnoresLegacyStoragePreference() {
        val intent = StoredFileHelper.getSystemPicker(context, "application/zip", null)

        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertEquals("application/zip", intent.type)
        assertNull(intent.component)
    }

    private fun grantLegacyStoragePermission() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            val command = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(
                "pm grant ${context.packageName} ${Manifest.permission.WRITE_EXTERNAL_STORAGE}"
            )
            ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
        }
    }

    private fun newTestDirectory() = File(context.getExternalFilesDir(null), "material-picker-${System.nanoTime()}").apply {
        assertTrue(mkdir())
    }

    private fun folderIntent(directory: File, allowCreateDir: Boolean = true) = Intent(context, FilePickerActivityHelper::class.java).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Modern production flows use SAF. This debug-only host keeps real picker behavior
            // without NNF canceling it for the obsolete WRITE_EXTERNAL_STORAGE permission.
            // Use the component name so shared androidTest sources also compile for minified hosts.
            setClassName(context.packageName, "org.schabi.newpipe.util.FilePickerTestActivity")
        }
        putExtra(AbstractFilePickerActivity.EXTRA_START_PATH, directory.absolutePath)
        putExtra(AbstractFilePickerActivity.EXTRA_MODE, AbstractFilePickerFragment.MODE_DIR)
        putExtra(AbstractFilePickerActivity.EXTRA_ALLOW_CREATE_DIR, allowCreateDir)
    }

    private fun picker(activity: FilePickerActivityHelper) = activity.supportFragmentManager.fragments
        .filterIsInstance<FilePickerActivityHelper.CustomFilePickerFragment>().single()

    private fun openNewFolder(activity: FilePickerActivityHelper): AlertDialog {
        val picker = picker(activity)
        picker.childFragmentManager.executePendingTransactions()
        val item = PopupMenu(activity, View(activity)).menu.add(0, FilePickerR.id.nnf_action_createdir, 0, "New folder")
        assertTrue(picker.onOptionsItemSelected(item))
        picker.childFragmentManager.executePendingTransactions()
        val fragment = picker.childFragmentManager.fragments.filterIsInstance<MaterialNewFolderDialog>().single()
        val dialog = fragment.requireDialog() as AlertDialog
        val background = dialog.window!!.decorView.background as InsetDrawable
        val shape = background.drawable as MaterialShapeDrawable
        assertTrue(shape.shapeAppearanceModel.topLeftCornerSize.getCornerSize(RectF(0f, 0f, 400f, 400f)) > 0f)
        return dialog
    }

    private fun folderInput(dialog: AlertDialog) = dialog.findViewById<TextInputEditText>(R.id.filePickerFolderName)!!

    private fun assertSelectedDirectory(scenario: ActivityScenario<FilePickerActivityHelper>, directory: File) {
        val result = scenario.result
        assertEquals(Activity.RESULT_OK, result.resultCode)
        assertEquals(directory.canonicalFile, Utils.getFileForUri(requireNotNull(result.resultData.data)))
    }

    private fun waitForCurrentDirectory(scenario: ActivityScenario<FilePickerActivityHelper>, directory: File) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        var currentPath = ""
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity { activity ->
                currentPath = activity.findViewById<TextView>(FilePickerR.id.nnf_current_dir).text.toString()
            }
            if (currentPath == directory.absolutePath) return
            SystemClock.sleep(50)
        }
        assertEquals(directory.absolutePath, currentPath)
    }
}
