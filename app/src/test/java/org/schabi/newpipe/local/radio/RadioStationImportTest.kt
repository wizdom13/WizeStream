/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.local.tv.TvPlaylistLimitException
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RadioStationImportTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val profile get() = ProfileManager.getActiveProfileId(app)
    private val store get() = RadioStationStore(app, profile)

    @Before
    fun setup() {
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit()
        app.getSharedPreferences(RadioStationStore.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun appendsAgainstLatestFavoritesOnceAndPreservesExistingMetadataAndOrder() {
        val existing = RadioStation(
            "Original name",
            "https://radio.example/first",
            "Lebanon",
            logoUrl = "https://radio.example/logo.png",
            stationId = "directory-id",
            genres = "Jazz,Blues",
            source = DirectStreamDescriptor.Source.RADIO_BROWSER
        )
        assertTrue(store.setFavorite(existing, true))
        val imported = listOf(
            existing.copy(name = "Imported name", details = "", logoUrl = null, genres = ""),
            RadioStation("New", "https://radio.example/new#one"),
            RadioStation("Duplicate", "https://radio.example/new#two")
        )
        // A station saved after the preview must also survive the eventual import.
        val latest = RadioStation("Latest", "https://radio.example/latest")
        assertTrue(store.setFavorite(latest, true))
        val result = requireNotNull(store.appendImported(imported))
        assertEquals(RadioStationImportResult(1, 2), result)
        assertEquals(listOf(existing, latest, imported[1].copy(url = "https://radio.example/new")), store.read())
        assertEquals(RadioStationImportResult(0, 3), store.appendImported(imported))
        assertEquals(listOf(existing, latest, imported[1].copy(url = "https://radio.example/new")), store.read())
    }

    @Test
    fun rejectedOrOversizedImportsLeaveTheCompleteSavedListUntouched() {
        val existing = RadioStation("Saved", "https://radio.example/saved")
        store.setFavorite(existing, true)
        assertThrows(IOException::class.java) {
            store.appendImported(listOf(RadioStation("Valid", "https://radio.example/new"), RadioStation("Invalid", "http://radio.example/unsafe")))
        }
        assertEquals(listOf(existing), store.read())
        assertThrows(TvPlaylistLimitException::class.java) {
            store.appendImported(List(RadioPlaylistFiles.MAX_STATIONS) { RadioStation("Radio $it", "https://radio.example/$it") })
        }
        assertEquals(listOf(existing), store.read())
    }

    @Test
    fun switchedAndDeletedProfilesCannotReceiveAnOldImport() {
        val original = profile
        val originalStore = RadioStationStore(app, original)
        val second = requireNotNull(ProfileManager.createProfile(app, "Second"))
        assertTrue(ProfileManager.setActiveProfile(app, second.id))
        val station = RadioStation("Imported", "https://radio.example/imported")
        assertNull(originalStore.appendImported(listOf(station)))
        assertTrue(originalStore.read().isEmpty())
        assertTrue(RadioStationStore(app, second.id).read().isEmpty())
        val secondStore = RadioStationStore(app, second.id)
        assertTrue(ProfileManager.setActiveProfile(app, original))
        assertTrue(ProfileManager.deleteProfile(app, second.id))
        assertNull(secondStore.appendImported(listOf(station)))
        assertTrue(secondStore.read().isEmpty())
    }

    @Test
    fun failedCommitRestoresMemoryAndPreservesAnInitiallyAbsentKey() {
        val preferences = app.getSharedPreferences(RadioStationStore.PREFERENCES, Context.MODE_PRIVATE)
        val first = RadioStation("First", "https://radio.example/first", genres = "Jazz")
        val second = RadioStation("Second", "https://radio.example/second", stationId = "directory-id")
        for (saved in listOf(emptyList(), listOf(first, second))) {
            preferences.edit().clear().commit()
            saved.forEach { store.setFavorite(it, true) }
            val before = preferences.getString(profile, null)
            val failing = FailingCommitPreferences(preferences)
            val context = object : ContextWrapper(app) {
                override fun getApplicationContext(): Context = this
                override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = if (name == RadioStationStore.PREFERENCES) failing else super.getSharedPreferences(name, mode)
            }
            assertThrows(IOException::class.java) {
                RadioStationStore(context, profile).appendImported(listOf(RadioStation("New", "https://radio.example/new")))
            }
            assertEquals(1, failing.commitCalls)
            assertEquals(before, preferences.getString(profile, null))
            assertEquals(saved.isNotEmpty(), preferences.contains(profile))
            assertEquals(saved, store.read())
        }
    }

    /** SharedPreferences changes its in-memory map even when the later disk commit fails. */
    private class FailingCommitPreferences(private val delegate: SharedPreferences) : SharedPreferences by delegate {
        var commitCalls = 0

        override fun edit(): SharedPreferences.Editor {
            val editor = delegate.edit()
            return object : SharedPreferences.Editor by editor {
                override fun putString(key: String, value: String?): SharedPreferences.Editor {
                    editor.putString(key, value)
                    return this
                }

                override fun remove(key: String): SharedPreferences.Editor {
                    editor.remove(key)
                    return this
                }

                override fun commit(): Boolean {
                    commitCalls++
                    editor.apply()
                    return false
                }
            }
        }
    }
}
