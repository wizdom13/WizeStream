/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.app.Application
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.menu.MenuBuilder
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import com.google.android.material.textfield.TextInputLayout
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RadioLibraryManagementTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val profile get() = ProfileManager.getActiveProfileId(app)
    private val store get() = RadioStationStore(app, profile)

    @Before
    fun setup() {
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit()
        app.getSharedPreferences(RadioStationStore.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun directoryRowsRebindSavedIndicatorWithoutReplacingTheStationList() {
        val station = RadioStation("Directory station", "https://radio.example/station")
        val host = Robolectric.buildActivity(Host::class.java).setup().visible()
        try {
            val adapter = RadioStationAdapter({}, {})
            adapter.submitList(listOf(station))
            val holder = adapter.onCreateViewHolder(FrameLayout(host.get()), 0)
            adapter.onBindViewHolder(holder, 0)
            assertEquals(View.GONE, holder.saved.visibility)
            adapter.updateSavedUrls(setOf(station.url))
            adapter.onBindViewHolder(holder, 0)
            assertEquals(View.VISIBLE, holder.saved.visibility)
            assertEquals(listOf(station), adapter.currentList)
            adapter.updateSavedUrls(emptySet())
            adapter.onBindViewHolder(holder, 0)
            assertEquals(View.GONE, holder.saved.visibility)
            assertEquals(listOf(station), adapter.currentList)
        } finally {
            host.pause().stop().destroy()
        }
    }

    @Test
    fun editorValidatesLogoAndClearsItWithoutOverwritingAnUneditedConcurrentName() {
        val original = RadioStation("Original", "https://radio.example/first", logoUrl = "https://radio.example/logo.png")
        val other = RadioStation("Other", "https://radio.example/other")
        store.appendImported(listOf(original, other))
        val host = Robolectric.buildActivity(Host::class.java).setup().visible()
        try {
            val fragment = TestFragment()
            host.get().supportFragmentManager.beginTransaction().add(R.id.fragment_holder, fragment).commitNow()
            fragment.library.showEdit(original, profile)
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            shadowOf(Looper.getMainLooper()).idle()
            val logo = requireNotNull(dialog.findViewById<EditText>(R.id.radio_edit_logo))
            logo.setText("http://radio.example/insecure.png")
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertNotNull(dialog.findViewById<TextInputLayout>(R.id.radio_edit_logo_layout)!!.error)
            assertEquals(listOf(original, other), store.read())
            assertEquals(0, fragment.changes)

            assertTrue(store.editMetadata(original.url, RadioStationMetadataChange(name = "Concurrent name")))
            assertTrue(store.move(original.url, RadioStationMove.DOWN))
            logo.setText("")
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            await { fragment.changes == 1 }
            assertFalse(dialog.isShowing)
            assertEquals(listOf(other, original.copy(name = "Concurrent name", logoUrl = null)), store.read())
        } finally {
            host.pause().stop().destroy()
        }
    }

    @Test
    fun cancelAndProfileSwitchDiscardEditorDrafts() {
        val owner = profile
        val original = RadioStation("Original", "https://radio.example/first")
        store.setFavorite(original, true)
        val host = Robolectric.buildActivity(Host::class.java).setup().visible()
        try {
            val fragment = TestFragment()
            host.get().supportFragmentManager.beginTransaction().add(R.id.fragment_holder, fragment).commitNow()
            fragment.library.showEdit(original, owner)
            val cancelled = ShadowDialog.getLatestDialog() as AlertDialog
            cancelled.findViewById<EditText>(R.id.radio_edit_name)!!.setText("Unsaved draft")
            cancelled.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(cancelled.isShowing)
            assertEquals(listOf(original), store.read())

            fragment.library.showEdit(original, owner)
            val stale = ShadowDialog.getLatestDialog() as AlertDialog
            val next = requireNotNull(ProfileManager.createProfile(app, "Next"))
            assertTrue(ProfileManager.setActiveProfile(app, next.id))
            fragment.library.checkProfile()
            assertFalse(stale.isShowing)
            assertEquals(listOf(original), RadioStationStore(app, owner).read())
            assertTrue(RadioStationStore(app, next.id).read().isEmpty())
            assertEquals(0, fragment.changes)
        } finally {
            host.pause().stop().destroy()
        }
    }

    @Test
    fun savedOrderMenuChoosesPresentationWithoutChangingStoredManualOrder() {
        val original = listOf(RadioStation("Zulu", "https://radio.example/z"), RadioStation("Alpha", "https://radio.example/a"))
        store.appendImported(original)
        val host = Robolectric.buildActivity(Host::class.java).setup().visible()
        try {
            val fragment = TestFragment()
            host.get().supportFragmentManager.beginTransaction().add(R.id.fragment_holder, fragment).commitNow()
            val menu = MenuBuilder(host.get()).also { host.get().onCreatePanelMenu(Window.FEATURE_OPTIONS_PANEL, it) }
            assertTrue(host.get().onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, menu.findItem(R.id.radio_saved_order)))
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(app.getString(R.string.radio_saved_order_manual), app.getString(R.string.radio_saved_order_name)), (0 until dialog.listView.count).map { dialog.listView.adapter.getItem(it) })
            assertEquals(0, dialog.listView.checkedItemPosition)
            assertTrue(dialog.listView.performItemClick(View(host.get()), 1, 1))
            await { fragment.changes == 1 }
            assertEquals(RadioSavedSortOrder.NAME, store.sortOrder())
            assertEquals(original, store.read())
            assertEquals(original.reversed(), store.sortOrder().arrange(store.read()))

            assertTrue(host.get().onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, menu.findItem(R.id.radio_saved_order)))
            val manual = ShadowDialog.getLatestDialog() as AlertDialog
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, manual.listView.checkedItemPosition)
            assertTrue(manual.listView.performItemClick(View(host.get()), 0, 0))
            await { fragment.changes == 2 }
            assertEquals(original, store.sortOrder().arrange(store.read()))
        } finally {
            host.pause().stop().destroy()
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(5)
        }
        throw AssertionError("Radio library operation did not finish")
    }

    class Host : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.DarkTheme)
            super.onCreate(savedInstanceState)
            setContentView(FrameLayout(this).apply { id = R.id.fragment_holder })
        }
    }

    class TestFragment : Fragment() {
        var changes = 0
        internal val library = RadioLibraryManagement(this, { true }) { changes++ }

        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = FrameLayout(requireContext())

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) = library.onViewCreated()

        override fun onDestroyView() {
            library.onDestroyView()
            super.onDestroyView()
        }
    }
}
