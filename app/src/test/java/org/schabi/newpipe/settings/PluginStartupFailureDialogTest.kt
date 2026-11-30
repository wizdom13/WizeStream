/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PluginStartupFailureDialogTest {
    @Test
    fun diagnosticIsSelectableCopyableAndDismissedWithItsView() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get().apply { setTheme(R.style.DarkTheme) }
        controller.setup()
        try {
            val container = FrameLayout(activity).apply { id = View.generateViewId() }
            activity.setContentView(container)
            val fragment = Host()
            activity.supportFragmentManager.beginTransaction().add(container.id, fragment).commitNow()
            val report = "Plugin: example.service\nNoClassDefFoundError: org/example/Api"
            val dialog = requireNotNull(PluginStartupFailureDialog.show(fragment, report))
            assertTrue(dialog.isShowing)
            val message = requireNotNull(dialog.findViewById<TextView>(android.R.id.message))
            assertEquals(report, message.text.toString())
            assertTrue(message.isTextSelectable)
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
            val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            assertEquals(report, clipboard.primaryClip?.getItemAt(0)?.text.toString())
            assertTrue(dialog.isShowing)
            activity.supportFragmentManager.beginTransaction().remove(fragment).commitNow()
            assertFalse(dialog.isShowing)
            assertNull(PluginStartupFailureDialog.show(fragment, report))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    class Host : Fragment() {
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = FrameLayout(requireContext())
    }
}
