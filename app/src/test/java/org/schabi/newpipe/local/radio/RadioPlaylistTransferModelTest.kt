/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.ViewModelStore
import androidx.preference.PreferenceManager
import java.io.File
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RadioPlaylistTransferModelTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val models = ViewModelStore()
    private var modelNumber = 0
    private lateinit var folder: File
    private val profile get() = ProfileManager.getActiveProfileId(app)
    private val station = RadioStation("Saved station", "https://radio.example/saved")

    @Before
    fun setup() {
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit()
        app.getSharedPreferences(RadioStationStore.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        folder = File(app.cacheDir, "radio-playlist-tests").apply { mkdirs() }
    }

    @After
    fun cleanup() {
        models.clear()
        folder.deleteRecursively()
    }

    @Test
    fun importPickerRetainsItsProfileAcrossRecreationAndRejectsALateResultAfterSwitching() {
        val original = profile
        val initial = model()
        assertTrue(initial.beginImport())
        val saved = initial.save()
        assertEquals(original, saved.getString("importProfile"))
        val other = requireNotNull(ProfileManager.createProfile(app, "Other"))
        assertTrue(ProfileManager.setActiveProfile(app, other.id))
        val restored = model().apply { restore(saved) }
        restored.receiveImport(input())
        idle()
        assertEquals(R.string.radio_playlist_profile_changed, message(restored).resource)
        assertTrue(RadioStationStore(app, original).read().isEmpty())
        assertTrue(RadioStationStore(app, other.id).read().isEmpty())
    }

    @Test
    fun previewSurvivesRecreationCancelDoesNotWriteAndConfirmationMergesTheLatestList() {
        val owner = profile
        val store = RadioStationStore(app, owner)
        store.setFavorite(station, true)
        val initial = model()
        assertTrue(initial.beginImport())
        initial.receiveImport(input())
        idle()
        val preview = initial.state.value as RadioPlaylistTransferState.Preview
        assertEquals(1, preview.existing)
        assertEquals(listOf(station), store.read())
        val saved = initial.save()
        assertEquals(owner, saved.getString("importProfile"))
        assertFalse(saved.containsKey("stations"))
        val restored = model().apply { restore(saved) }
        idle()
        assertEquals(preview, restored.state.value)
        restored.cancel()
        assertEquals(listOf(station), store.read())

        assertTrue(restored.beginImport())
        restored.receiveImport(input())
        idle()
        val newest = RadioStation("Saved during preview", "https://radio.example/latest")
        store.setFavorite(newest, true)
        restored.confirmImport()
        idle()
        assertEquals(listOf(station, newest, RadioStation("New station", "https://radio.example/new", source = org.schabi.newpipe.player.playqueue.DirectStreamDescriptor.Source.CUSTOM)), store.read())
        assertEquals(listOf(1, 1, 1), message(restored).counts)
        assertEquals(owner, message(restored).importedProfile)
    }

    @Test
    fun exportPickerRestoresTheChosenFormatAndDoesNotAcceptAnotherFormatsCallback() {
        RadioStationStore(app, profile).setFavorite(station, true)
        val initial = model()
        initial.beginExport(RadioPlaylistFormat.PLS)
        idle()
        assertTrue(initial.state.value is RadioPlaylistTransferState.PickExport)
        initial.exportPickerLaunched()
        val restored = model().apply { restore(initial.save()) }
        val destination = File(folder, "stations.pls").apply { writeText("unchanged") }
        restored.receiveExport(RadioPlaylistFormat.M3U, Uri.fromFile(destination))
        idle()
        assertEquals("unchanged", destination.readText())
        restored.receiveExport(RadioPlaylistFormat.PLS, Uri.fromFile(destination))
        idle()
        assertTrue(destination.readText().startsWith("[playlist]\n"))
        assertEquals(listOf(station.url), RadioPlaylistFiles.parse(destination.readText()).stations.map { it.url })
        assertEquals(listOf(1), message(restored).counts)
    }

    @Test
    fun cancelledAndDeletedProfileExportsDoNotTouchTheChosenDestination() {
        val owner = requireNotNull(ProfileManager.createProfile(app, "Export owner"))
        assertTrue(ProfileManager.setActiveProfile(app, owner.id))
        RadioStationStore(app, owner.id).setFavorite(station, true)
        val initial = model()
        initial.beginExport(RadioPlaylistFormat.M3U)
        idle()
        initial.exportPickerLaunched()
        initial.receiveExport(RadioPlaylistFormat.M3U, null)
        assertTrue(initial.save().getString("exportProfile") == null)

        initial.beginExport(RadioPlaylistFormat.M3U)
        idle()
        initial.exportPickerLaunched()
        val saved = initial.save()
        assertTrue(ProfileManager.setActiveProfile(app, ProfileManager.DEFAULT_PROFILE_ID))
        assertTrue(ProfileManager.deleteProfile(app, owner.id))
        val destination = File(folder, "existing.m3u").apply { writeText("existing contents") }
        val restored = model().apply { restore(saved) }
        restored.receiveExport(RadioPlaylistFormat.M3U, Uri.fromFile(destination))
        idle()
        assertEquals("existing contents", destination.readText())
        assertEquals(R.string.radio_playlist_profile_changed, message(restored).resource)
    }

    private fun input(): Uri = Uri.fromFile(
        File(folder, "stations.m3u").apply {
            writeText("#EXTM3U\n#EXTINF:-1,Imported replacement\n${station.url}\n#EXTINF:-1,New station\nhttps://radio.example/new\nhttp://radio.example/unsupported\n")
        }
    )

    private fun model(): RadioPlaylistTransferModel = RadioPlaylistTransferModel(app, Dispatchers.Unconfined).also {
        models.put("model-${modelNumber++}", it)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun message(model: RadioPlaylistTransferModel) = model.state.value as RadioPlaylistTransferState.Message
}
