/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.menu.MenuBuilder
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.preference.PreferenceManager
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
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
import org.robolectric.shadows.ShadowToast
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RadioPlaylistTransferUiTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Before
    fun setup() {
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit()
        app.getSharedPreferences(RadioStationStore.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun overflowMenuOpensSafImportAndCancelLeavesSavedStationsUntouched() {
        val host = Robolectric.buildActivity(Host::class.java).setup().visible()
        try {
            host.get().supportFragmentManager.beginTransaction().add(R.id.fragment_holder, TransferFragment()).commitNow()
            val menu = MenuBuilder(host.get()).also { host.get().onCreatePanelMenu(Window.FEATURE_OPTIONS_PANEL, it) }
            assertNotNull(menu.findItem(R.id.radio_import_playlists))
            assertNotNull(menu.findItem(R.id.radio_export_playlists))
            assertTrue(host.get().onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, menu.findItem(R.id.radio_import_playlists)))
            val picker = requireNotNull(shadowOf(host.get()).nextStartedActivityForResult)
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.intent.action)
            assertTrue(picker.intent.hasCategory(Intent.CATEGORY_OPENABLE))
            assertTrue(host.get().activityResultRegistry.dispatchResult(picker.requestCode, Activity.RESULT_CANCELED, null))
            assertTrue(RadioStationStore(app, ProfileManager.getActiveProfileId(app)).read().isEmpty())
        } finally {
            host.pause().stop().destroy()
        }
    }

    @Test
    fun exportMenuSelectsPlsMimeAndKeepsItsFormatAcrossActivityRecreation() {
        val application = app
        val owner = ProfileManager.getActiveProfileId(application)
        val station = RadioStation("إذاعة", "https://radio.example/live")
        assertTrue("The export fixture must save its station", RadioStationStore(application, owner).setFavorite(station, true))
        assertEquals("The saved station must be visible before creating the host", listOf(station), RadioStationStore(application, owner).read())
        val host = Robolectric.buildActivity(Host::class.java).setup().visible()
        val destination = File(application.cacheDir, "radio-export-ui.pls")
        try {
            assertSame(application, host.get().application)
            assertSame(application, host.get().applicationContext)
            assertEquals("Host creation must preserve the saved list", listOf(station), RadioStationStore(host.get(), owner).read())
            val fragment = TransferFragment()
            host.get().supportFragmentManager.beginTransaction().add(R.id.fragment_holder, fragment).commitNow()
            val model = ViewModelProvider(fragment)[RadioPlaylistTransferModel::class.java]
            assertSame("The model must use this test's Application, not a previous test's cached factory", application, model.getApplication<Application>())
            assertEquals(owner, ProfileManager.getActiveProfileId(model.getApplication()))
            assertEquals("The model must see the seeded station", listOf(station), RadioStationStore(model.getApplication(), owner).read())
            val menu = MenuBuilder(host.get()).also { host.get().onCreatePanelMenu(Window.FEATURE_OPTIONS_PANEL, it) }
            assertTrue(host.get().onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, menu.findItem(R.id.radio_export_playlists)))
            val formats = ShadowDialog.getLatestDialog() as AlertDialog
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(formats.isShowing)
            assertEquals(listOf("M3U (.m3u)", "PLS (.pls)"), (0 until formats.listView.count).map { formats.listView.adapter.getItem(it) })
            assertTrue(formats.listView.performItemClick(View(host.get()), 1, 1))
            var picker: org.robolectric.shadows.ShadowActivity.IntentForResult? = null
            await({ "Export picker: state=${model.state.value}, format=${model.save().getString("exportFormat")}, toast=${ShadowToast.getTextOfLatestToast()}" }) {
                picker = shadowOf(host.get()).nextStartedActivityForResult
                picker != null
            }
            val launched = requireNotNull(picker)
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, launched.intent.action)
            assertEquals("audio/x-scpls", launched.intent.type)
            assertEquals("WizeStream-radio.pls", launched.intent.getStringExtra(Intent.EXTRA_TITLE))
            host.recreate()
            val restored = host.get().supportFragmentManager.findFragmentById(R.id.fragment_holder) as TransferFragment
            val restoredModel = ViewModelProvider(restored)[RadioPlaylistTransferModel::class.java]
            assertSame("Activity recreation must retain the pending export model", model, restoredModel)
            assertSame(application, restoredModel.getApplication<Application>())
            assertTrue(host.get().activityResultRegistry.dispatchResult(launched.requestCode, Activity.RESULT_OK, Intent().setData(Uri.fromFile(destination))))
            await { ShadowToast.getTextOfLatestToast() == app.getString(R.string.radio_playlist_exported, 1) }
            assertTrue(destination.readText().startsWith("[playlist]\n"))
            assertEquals(listOf(station.url), RadioPlaylistFiles.parse(destination.readText()).stations.map { it.url })
            assertEquals(listOf(station), RadioStationStore(app, owner).read())
        } finally {
            host.pause().stop().destroy()
            destination.delete()
        }
    }

    private fun await(details: () -> String = { "" }, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(5)
        }
        throw AssertionError("Radio playlist operation did not finish. ${details()}")
    }

    class Host : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.DarkTheme)
            super.onCreate(savedInstanceState)
            setContentView(FrameLayout(this).apply { id = R.id.fragment_holder })
        }
    }

    class TransferFragment : Fragment() {
        private val transfer = RadioPlaylistTransfer(this) {}

        // Robolectric creates an Application per test; AndroidViewModelFactory.getInstance()
        // retains the first one. Use the current host without changing production dispatchers.
        override val defaultViewModelProviderFactory: ViewModelProvider.Factory
            get() = ViewModelProvider.AndroidViewModelFactory(requireActivity().application)

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            transfer.onCreate(savedInstanceState)
        }

        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = FrameLayout(requireContext())

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) = transfer.onViewCreated()

        override fun onResume() {
            super.onResume()
            transfer.onResume()
        }

        override fun onSaveInstanceState(outState: Bundle) {
            super.onSaveInstanceState(outState)
            transfer.onSaveInstanceState(outState)
        }

        override fun onDestroyView() {
            transfer.onDestroyView()
            super.onDestroyView()
        }
    }
}
