/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.util

import android.app.Application
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.textfield.TextInputEditText
import com.nononsenseapps.filepicker.FilePickerActivity
import com.nononsenseapps.filepicker.NewItemFragment
import com.nononsenseapps.filepicker.R as FilePickerR
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26], application = Application::class)
class MaterialNewFolderDialogTest {
    @Test
    fun materialFolderInputPreservesValidationAndTheAndroid8PickerToolbar() {
        for (theme in listOf(R.string.light_theme_key, R.string.dark_theme_key, R.string.black_theme_key)) {
            fixture(theme).use { fixture ->
                val activity = fixture.controller.get()
                val pickerLayout = LayoutInflater.from(activity).inflate(
                    FilePickerR.layout.nnf_fragment_filepicker,
                    FrameLayout(activity),
                    false
                )
                assertNotNull(pickerLayout.findViewById(FilePickerR.id.nnf_picker_toolbar))
                val dialog = fixture.dialog()
                val input = dialog.findViewById<TextInputEditText>(R.id.filePickerFolderName)!!
                val confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                assertFalse(confirm.isEnabled)
                for (invalid in listOf("", ".", "..", "parent/child")) {
                    input.setText(invalid)
                    assertFalse("Invalid folder name: $invalid", confirm.isEnabled)
                }
                // NoNonsense accepts spaces and Unicode; the new presentation keeps those rules.
                for (valid in listOf(" ", " leading and trailing ", "Folder #é")) {
                    input.setText(valid)
                    assertTrue("Valid folder name: $valid", confirm.isEnabled)
                }
                val background = dialog.window!!.decorView.background as InsetDrawable
                val shape = background.drawable as MaterialShapeDrawable
                assertTrue(shape.shapeAppearanceModel.topLeftCornerSize.getCornerSize(RectF(0f, 0f, 400f, 400f)) > 0f)
                confirm.performClick()
                fixture.drain()
                assertEquals(listOf("Folder #é"), fixture.parent().createdNames)
                assertFalse(dialog.isShowing)
            }
        }
    }

    @Test
    fun cancellingAValidNameDoesNotNotifyThePicker() {
        fixture().use { fixture ->
            val dialog = fixture.dialog()
            dialog.findViewById<TextInputEditText>(R.id.filePickerFolderName)!!.setText("Cancelled")
            assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            fixture.drain()
            assertTrue(fixture.parent().createdNames.isEmpty())
            assertFalse(dialog.isShowing)
        }
    }

    @Test
    fun recreationRestoresTheNameAndCallsTheRestoredPickerExactlyOnce() {
        fixture().use { fixture ->
            val originalParent = fixture.parent()
            fixture.dialog().findViewById<TextInputEditText>(R.id.filePickerFolderName)!!.setText("Restored #é")
            fixture.controller.recreate()
            fixture.drain()
            val dialog = fixture.dialog()
            assertEquals("Restored #é", dialog.findViewById<TextInputEditText>(R.id.filePickerFolderName)!!.text.toString())
            val confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            assertTrue(confirm.isEnabled)
            confirm.performClick()
            fixture.drain()
            assertEquals(listOf("Restored #é"), fixture.parent().createdNames)
            assertTrue(originalParent.createdNames.isEmpty())
        }
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-large-mdpi")
    fun tabletPickerRoundsItsWindowAndPreservesTheLegacyWindowGeometry() {
        val palettes = listOf(
            R.string.light_theme_key to R.color.light_m3_surface_container_high_color,
            R.string.dark_theme_key to R.color.dark_m3_surface_container_high_color,
            R.string.black_theme_key to R.color.black_m3_surface_container_high_color
        )
        for ((theme, surface) in palettes) {
            val restore = selectTheme(theme)
            val legacy = Robolectric.buildActivity(LegacyPickerActivity::class.java).create()
            val controller = Robolectric.buildActivity(FilePickerActivityHelper::class.java).create()
            try {
                val activity = controller.get()
                val window = activity.window
                val decor = window.decorView
                assertTrue(window.isFloating)
                assertTrue(decor.clipToOutline)
                val background = decor.background as MaterialShapeDrawable
                val bounds = RectF(0f, 0f, 800f, 1280f)
                val corners = background.shapeAppearanceModel
                for (corner in listOf(corners.topLeftCornerSize, corners.topRightCornerSize, corners.bottomLeftCornerSize, corners.bottomRightCornerSize)) {
                    assertEquals(28f * activity.resources.displayMetrics.density, corner.getCornerSize(bounds), 0.1f)
                }
                assertEquals(activity.getColor(surface), background.fillColor!!.defaultColor)
                assertEquals(legacy.get().window.attributes.width, window.attributes.width)
                assertEquals(legacy.get().window.attributes.height, window.attributes.height)
                assertEquals(padding(legacy.get().window.decorView), padding(decor))
                window.setLayout(420, 580)
                decor.setPadding(3, 5, 7, 11)
                FilePickerDialogTheme.applyToFloatingWindow(activity)
                assertEquals(420, window.attributes.width)
                assertEquals(580, window.attributes.height)
                assertEquals(Rect(3, 5, 7, 11), padding(decor))
            } finally {
                controller.destroy()
                legacy.destroy()
                restore()
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-normal-mdpi")
    fun phonePickerKeepsItsNormalWindowAndBackground() {
        for (theme in listOf(R.string.light_theme_key, R.string.dark_theme_key, R.string.black_theme_key)) {
            val restore = selectTheme(theme)
            val legacy = Robolectric.buildActivity(LegacyPickerActivity::class.java).create()
            val controller = Robolectric.buildActivity(FilePickerActivityHelper::class.java).create()
            try {
                val activity = controller.get()
                val window = activity.window
                val decor = window.decorView
                assertFalse(window.isFloating)
                assertEquals(legacy.get().window.decorView.clipToOutline, decor.clipToOutline)
                val background = decor.background as ColorDrawable
                val expectedColor = if (theme == R.string.light_theme_key) R.color.light_background_color else R.color.dark_background_color
                assertEquals(activity.getColor(expectedColor), background.color)
                val width = window.attributes.width
                val height = window.attributes.height
                decor.setPadding(3, 5, 7, 11)
                FilePickerDialogTheme.applyToFloatingWindow(activity)
                assertSame(background, decor.background)
                assertEquals(width, window.attributes.width)
                assertEquals(height, window.attributes.height)
                assertEquals(Rect(3, 5, 7, 11), padding(decor))
            } finally {
                controller.destroy()
                legacy.destroy()
                restore()
            }
        }
    }

    private fun padding(view: View) = Rect(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom)

    private fun selectTheme(theme: Int): () -> Unit {
        val application = RuntimeEnvironment.getApplication()
        val preferences = PreferenceManager.getDefaultSharedPreferences(application)
        val themeKey = application.getString(R.string.theme_key)
        val previousTheme = preferences.getString(themeKey, null)
        preferences.edit().putString(themeKey, application.getString(theme)).commit()
        return {
            preferences.edit().apply {
                if (previousTheme == null) remove(themeKey) else putString(themeKey, previousTheme)
            }.commit()
        }
    }

    private fun fixture(theme: Int = R.string.light_theme_key): Fixture {
        val restore = selectTheme(theme)
        val controller = Robolectric.buildActivity(PickerActivity::class.java).setup().visible()
        val parent = PickerParent()
        controller.get().supportFragmentManager.beginTransaction().add(parent, "picker").commitNow()
        MaterialNewFolderDialog().showNow(parent.childFragmentManager, "new_folder")
        return Fixture(controller, restore).also { it.drain() }
    }

    class PickerActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(if (ThemeHelper.isLightThemeSelected(this)) R.style.FilePickerThemeLight else R.style.FilePickerThemeDark)
            super.onCreate(savedInstanceState)
        }
    }

    class PickerParent : Fragment(), NewItemFragment.OnNewFolderListener {
        val createdNames = mutableListOf<String>()
        override fun onNewFolder(name: String) {
            createdNames += name
        }
    }

    class LegacyPickerActivity : FilePickerActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(if (ThemeHelper.isLightThemeSelected(this)) R.style.FilePickerThemeLight else R.style.FilePickerThemeDark)
            super.onCreate(savedInstanceState)
        }
    }

    private class Fixture(val controller: ActivityController<PickerActivity>, private val restore: () -> Unit) : AutoCloseable {
        fun parent() = controller.get().supportFragmentManager.findFragmentByTag("picker") as PickerParent
        fun dialog() = (parent().childFragmentManager.findFragmentByTag("new_folder") as MaterialNewFolderDialog).requireDialog() as AlertDialog
        fun drain() = shadowOf(Looper.getMainLooper()).idle()
        override fun close() {
            controller.pause().stop().destroy()
            drain()
            restore()
        }
    }
}
