/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import java.io.IOException
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RadioStationManagementTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val profile get() = ProfileManager.getActiveProfileId(app)
    private val preferences get() = app.getSharedPreferences(RadioStationStore.PREFERENCES, Context.MODE_PRIVATE)
    private val store get() = RadioStationStore(app, profile)

    @Before
    fun setup() {
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit()
        preferences.edit().clear().commit()
    }

    @Test
    fun editsKeepCurrentPositionAndUneditedMetadataAfterOtherLibraryChanges() {
        val original = station("first").copy(
            details = "Lebanon", hls = true, logoUrl = "https://radio.example/old.png",
            stationId = "custom-id", country = "Lebanon", language = "Arabic", genres = "Jazz,Blues",
            websiteUrl = "https://radio.example/", codec = "AAC", bitrateKbps = 128
        )
        val second = station("second")
        val third = station("third")
        store.appendImported(listOf(original, second))
        val other = RadioStationStore(app, profile)
        assertTrue(other.editMetadata(original.url, RadioStationMetadataChange(logo = RadioStationMetadataChange.Logo("https://radio.example/new.png#art"))))
        assertTrue(other.move(original.url, RadioStationMove.DOWN))
        other.appendImported(listOf(third))

        assertTrue(store.editMetadata(original.url, RadioStationMetadataChange(name = "  New name  ")))
        val edited = original.copy(name = "New name", logoUrl = "https://radio.example/new.png")
        assertEquals(listOf(second, edited, third), store.read())
        // A favorite action from the original playback snapshot must not undo the edit or order.
        assertTrue(store.setFavorite(original, true))
        assertEquals(listOf(second, edited, third), store.read())
        assertTrue(store.editMetadata(original.url, RadioStationMetadataChange(logo = RadioStationMetadataChange.Logo(null))))
        assertEquals(listOf(second, edited.copy(logoUrl = null), third), store.read())
    }

    @Test
    fun bulkFavoritesPreserveLatestMetadataAndRemoveOnlySelectedStations() {
        val first = station("first")
        val second = station("second")
        val third = station("third")
        assertTrue(store.setFavorites(listOf(first, second), true))
        assertTrue(store.editMetadata(first.url, RadioStationMetadataChange(name = "Edited")))
        assertTrue(store.setFavorites(listOf(first, third, third), true))
        assertEquals(listOf(first.copy(name = "Edited"), second, third), store.read())
        assertTrue(store.setFavorites(listOf(first, third), false))
        assertEquals(listOf(second), store.read())
    }

    @Test
    fun concurrentEditsMovesAndImportsKeepEveryLatestRecord() {
        val owner = profile
        val first = station("first")
        val second = station("second")
        val third = station("third")
        val imported = station("imported")
        store.appendImported(listOf(first, second, third))
        val start = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(3)
        try {
            val tasks = listOf<() -> Unit>(
                { assertTrue(RadioStationStore(app, owner).editMetadata(first.url, RadioStationMetadataChange(name = "Edited"))) },
                { assertTrue(RadioStationStore(app, owner).move(second.url, RadioStationMove.UP)) },
                { assertEquals(RadioStationImportResult(1, 0), RadioStationStore(app, owner).appendImported(listOf(imported))) }
            ).map { operation ->
                workers.submit {
                    check(start.await(5, TimeUnit.SECONDS))
                    operation()
                }
            }
            start.countDown()
            tasks.forEach { it.get(5, TimeUnit.SECONDS) }
            assertEquals(listOf(second, first.copy(name = "Edited"), third, imported), store.read())
        } finally {
            workers.shutdownNow()
        }
    }

    @Test
    fun legacyStationsStayEditableWithoutInventingDirectoryProvenance() {
        val legacy = requireNotNull(RadioStation.fromJson(JSONObject("""{"name":"Legacy","url":"https://radio.example/legacy"}""")))
        val directory = station("directory").copy(source = DirectStreamDescriptor.Source.RADIO_BROWSER, stationId = "directory-id")
        store.appendImported(listOf(legacy, directory))
        assertTrue(store.editMetadata(legacy.url, RadioStationMetadataChange(name = "Renamed", logo = RadioStationMetadataChange.Logo("https://radio.example/logo.png"))))
        assertFalse(store.editMetadata(directory.url, RadioStationMetadataChange(name = "Wrong source")))
        val saved = store.read()
        assertEquals(legacy.copy(name = "Renamed", logoUrl = "https://radio.example/logo.png"), saved.first())
        assertEquals(DirectStreamDescriptor.Source.UNKNOWN, saved.first().queueItem(profile).directStreamDescriptor!!.source)
        assertEquals(directory, saved.last())
    }

    @Test
    fun invalidEditsAndStaleRemovedStationsCannotReplaceTheLibrary() {
        val first = station("first")
        val second = station("second")
        store.appendImported(listOf(first, second))
        val before = preferences.getString(profile, null)
        assertThrows(IllegalArgumentException::class.java) { store.editMetadata(first.url, RadioStationMetadataChange(name = "  ")) }
        listOf("http://radio.example/logo", "content://images/logo", "https://user:password@radio.example/logo").forEach { url ->
            assertThrows(IllegalArgumentException::class.java) {
                store.editMetadata(first.url, RadioStationMetadataChange(name = "Do not save", logo = RadioStationMetadataChange.Logo(url)))
            }
        }
        assertEquals(before, preferences.getString(profile, null))
        assertTrue(store.move(first.url, RadioStationMove.UP))
        assertTrue(store.move(second.url, RadioStationMove.DOWN))
        assertEquals(before, preferences.getString(profile, null))
        store.setFavorite(first, false)
        assertFalse(store.editMetadata(first.url, RadioStationMetadataChange(name = "Stale editor")))
        assertFalse(store.move(first.url, RadioStationMove.DOWN))
        assertEquals(listOf(second), store.read())
    }

    @Test
    fun switchedAndDeletedProfilesRejectEditsMovesAndViewSettings() {
        val owner = profile
        val originalStore = RadioStationStore(app, owner)
        val first = station("first")
        val second = station("second")
        originalStore.appendImported(listOf(first, second))
        val other = requireNotNull(ProfileManager.createProfile(app, "Other"))
        assertTrue(ProfileManager.setActiveProfile(app, other.id))
        assertFalse(originalStore.editMetadata(first.url, RadioStationMetadataChange(name = "Wrong profile")))
        assertFalse(originalStore.move(second.url, RadioStationMove.UP))
        assertFalse(originalStore.setSortOrder(RadioSavedSortOrder.NAME))
        assertEquals(listOf(first, second), originalStore.read())
        assertTrue(store.read().isEmpty())
        assertTrue(ProfileManager.setActiveProfile(app, owner))
        assertTrue(ProfileManager.deleteProfile(app, other.id))
        val deleted = RadioStationStore(app, other.id)
        assertFalse(deleted.editMetadata(first.url, RadioStationMetadataChange(name = "Deleted")))
        assertFalse(deleted.move(first.url, RadioStationMove.DOWN))
        assertFalse(deleted.setSortOrder(RadioSavedSortOrder.NAME))
    }

    @Test
    fun alphabeticalViewKeepsManualOrderAndExistingJsonAndPlaybackSnapshots() {
        val first = station("zulu").copy(name = "Zulu", logoUrl = "https://radio.example/zulu.png")
        val second = station("b").copy(name = "alpha")
        val third = station("a").copy(name = "Alpha")
        val manual = listOf(first, second, third)
        store.appendImported(manual)
        val playing = requireNotNull(RadioPlaybackQueue.create(manual, first, profile))
        val before = preferences.getString(profile, null)
        assertTrue(store.setSortOrder(RadioSavedSortOrder.NAME))
        val displayed = store.sortOrder().arrange(store.read(), Locale.US)
        assertEquals(listOf(third, second, first), displayed)
        assertEquals(before, preferences.getString(profile, null))
        assertEquals(manual, store.read())
        val sortedQueue = requireNotNull(RadioPlaybackQueue.create(displayed, first, profile))
        assertEquals(2, sortedQueue.index)
        assertEquals(0, playing.index)
        assertEquals("Zulu", playing.item!!.title)
        assertTrue(store.move(third.url, RadioStationMove.UP))
        assertTrue(store.editMetadata(first.url, RadioStationMetadataChange(name = "Edited")))
        assertEquals("Zulu", playing.item!!.title)

        // Existing ZIP backup serializes this unchanged RadioStation JSON array in manual order.
        val array = JSONArray(preferences.getString(profile, null))
        val restored = (0 until array.length()).map { requireNotNull(RadioStation.fromJson(array.getJSONObject(it))) }
        assertEquals(listOf(first.copy(name = "Edited"), third, second), restored)
        assertTrue(store.setSortOrder(RadioSavedSortOrder.MANUAL))
        assertEquals(restored, store.sortOrder().arrange(store.read()))
        store.delete()
        assertEquals(RadioSavedSortOrder.MANUAL, store.sortOrder())
    }

    @Test
    fun failedMetadataOrOrderCommitRestoresThePreviousInMemoryLibrary() {
        val first = station("first")
        val second = station("second")
        store.appendImported(listOf(first, second))
        val before = preferences.getString(profile, null)
        val delegate = preferences
        val failing = object : SharedPreferences by delegate {
            override fun edit(): SharedPreferences.Editor {
                val editor = delegate.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun putString(key: String, value: String?): SharedPreferences.Editor {
                        editor.putString(key, value)
                        return this
                    }

                    override fun commit(): Boolean {
                        editor.apply()
                        return false
                    }
                }
            }
        }
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = if (name == RadioStationStore.PREFERENCES) failing else super.getSharedPreferences(name, mode)
        }
        val target = RadioStationStore(context, profile)
        assertThrows(IOException::class.java) { target.editMetadata(first.url, RadioStationMetadataChange(name = "Unsaved")) }
        assertEquals(before, preferences.getString(profile, null))
        assertThrows(IOException::class.java) { target.move(second.url, RadioStationMove.UP) }
        assertEquals(before, preferences.getString(profile, null))
        assertEquals(listOf(first, second), store.read())
    }

    private fun station(id: String) = RadioStation(id, "https://radio.example/$id", source = DirectStreamDescriptor.Source.CUSTOM)
}
