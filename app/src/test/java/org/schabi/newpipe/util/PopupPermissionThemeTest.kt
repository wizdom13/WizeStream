/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.util

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.ContextThemeWrapper
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSettings
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PopupPermissionThemeTest {
    @Test
    fun permissionDialogUsesTheOwningAppCompatActivity() {
        ShadowSettings.setCanDrawOverlays(false)
        val controller = Robolectric.buildActivity(PermissionHostActivity::class.java).setup().visible()
        try {
            val caller = ContextThemeWrapper(
                controller.get(),
                android.R.style.Theme_Material_Light_Dialog
            )

            assertFalse(PermissionHelper.checkSystemAlertWindowPermission(caller))
            assertSame(controller.get(), PermissionHelper.findActivity(caller))
            val dialog = ShadowDialog.getLatestDialog()
            assertTrue(dialog is AlertDialog && dialog.isShowing)
        } finally {
            ShadowDialog.getLatestDialog()?.dismiss()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun applicationContextFallsBackToOverlaySettings() {
        ShadowSettings.setCanDrawOverlays(false)
        val application = RuntimeEnvironment.getApplication()

        assertFalse(PermissionHelper.checkSystemAlertWindowPermission(application))

        val intent = shadowOf(application).nextStartedActivity
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, intent.action)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    class PermissionHostActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.LightTheme)
            super.onCreate(savedInstanceState)
        }
    }
}
