/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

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
import org.robolectric.shadows.ShadowDialog
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ContentTranslationDialogTest {
    @Test
    fun oversizedInputIsRejectedWithoutReplacingSourceAndDuplicateDialogIsPrevented() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get().apply { setTheme(R.style.DarkTheme) }
        controller.setup()
        try {
            val container = FrameLayout(activity).apply { id = View.generateViewId() }
            activity.setContentView(container)
            val owner = Host()
            activity.supportFragmentManager.beginTransaction().add(container.id, owner).commitNow()
            val source = "日".repeat(ContentTranslationDialog.MAX_TEXT_LENGTH + 50)
            val text = owner.requireView() as TextView
            text.text = source
            ContentTranslationDialog.show(owner, source)
            ContentTranslationDialog.show(owner, "other")
            val fragments = owner.childFragmentManager.fragments
            assertEquals(1, fragments.size)
            val dialog = (fragments.single() as ContentTranslationDialog).requireDialog() as AlertDialog
            assertTrue(dialog.isShowing)
            assertEquals(
                activity.getString(R.string.content_translation_too_long),
                dialog.findViewById<TextView>(android.R.id.message)?.text?.toString()
            )
            assertEquals(source, text.text.toString())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(sdk = [23])
    fun noTranslationDialogOnUnsupportedAndroidVersions() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get().apply { setTheme(R.style.DarkTheme) }
        controller.setup()
        try {
            val container = FrameLayout(activity).apply { id = View.generateViewId() }
            activity.setContentView(container)
            val owner = Host()
            activity.supportFragmentManager.beginTransaction().add(container.id, owner).commitNow()
            ContentTranslationDialog.show(owner, "日本語")
            assertNull(owner.childFragmentManager.findFragmentByTag("content_translation"))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun metadataActionsPreserveCopyAndRetireWithTheView() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get().apply { setTheme(R.style.DarkTheme) }
        controller.setup()
        try {
            val container = FrameLayout(activity).apply { id = View.generateViewId() }
            activity.setContentView(container)
            val owner = Host()
            activity.supportFragmentManager.beginTransaction().add(container.id, owner).commitNow()
            val source = "日本語のタイトル"
            val title = owner.requireView() as TextView
            title.text = source
            ContentTextActions.bindLongPress(owner, title)
            assertTrue(title.performLongClick())
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            dialog.listView.performItemClick(null, 0, 0L)
            val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            assertEquals(source, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            assertEquals(source, title.text.toString())
            assertTrue(title.performLongClick())
            val second = ShadowDialog.getLatestDialog() as AlertDialog
            activity.supportFragmentManager.beginTransaction().remove(owner).commitNow()
            assertFalse(second.isShowing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(sdk = [23])
    fun oldAndroidKeepsCopyWithoutTranslation() {
        assertFalse(ContentTextActions.canTranslate("中文"))
    }

    class Host : Fragment() {
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = TextView(requireContext())
    }
}
