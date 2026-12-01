/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.app.Application
import android.os.Bundle
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RadioStationGenresTest {
    @Test
    fun fullDirectoryGenreListSurvivesSavingAndReloading() {
        val genres = (1..150).joinToString(",") { "genre-$it" }
        assertTrue(genres.length > 512)
        val response = JSONArray().put(
            JSONObject().put("name", "Station").put("url", "https://example.test/radio")
                .put("country", "Lebanon").put("language", "arabic").put("tags", genres)
        )
        val station = RadioDirectory.parse(response.toString()).single()
        val restored = requireNotNull(RadioStation.fromJson(station.json()))
        assertEquals(genres, restored.genres)
        assertEquals((1..150).map { "genre-$it" }, RadioStationGenres.values(restored))
    }

    @Test
    fun oversizedGenreMetadataKeepsOnlyCompleteTagsWithinTheUtf8ByteLimit() {
        val first = "é".repeat(32_760)
        val retained = "$first,jazz"
        val oversized = "$retained,oversized-final-genre"
        assertTrue(oversized.toByteArray(Charsets.UTF_8).size > 65_536)
        val station = RadioStation("Station", "https://example.test/radio", details = oversized, genres = oversized)
        val serialized = station.json()
        assertEquals(retained, serialized.getString("genres"))
        assertEquals(retained, RadioStation.fromJson(serialized)!!.genres)
        assertEquals(oversized, serialized.getString("details"))
        assertEquals(listOf(first, "jazz"), RadioStationGenres.values(station))
        val exactLimit = "x".repeat(65_536)
        assertEquals(exactLimit, RadioStationGenres.forStorage("$exactLimit,next"))
    }

    @Test
    fun blankAndDuplicateTagsDoNotCreateEmptyOrRepeatedActions() {
        val station = RadioStation("Station", "https://example.test/radio", genres = " Rock, ,rhythm & blues,ROCK, rock , jazz ,")
        assertEquals(listOf("Rock", "rhythm & blues", "jazz"), RadioStationGenres.values(station))
        assertTrue(RadioStationGenres.values(station.copy(genres = " , , ")).isEmpty())
    }

    @Test
    fun genreDialogSelectsTheDisplayedGenreAndCancelDoesNotSelect() {
        Robolectric.buildActivity(TestActivity::class.java).setup().visible().use { host ->
            val chosen = mutableListOf<String>()
            val station = RadioStation("Station", "https://example.test/radio", genres = "Rock,,rhythm & blues,ROCK,jazz")
            RadioStationGenres.show(host.get(), station) { chosen += it }
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(3, dialog.listView.adapter.count)
            assertEquals("rhythm & blues", dialog.listView.adapter.getItem(1))
            dialog.listView.performItemClick(null, 1, 1)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf("rhythm & blues"), chosen)
            assertFalse(dialog.isShowing)

            RadioStationGenres.show(host.get(), station) { chosen += it }
            val cancelled = ShadowDialog.getLatestDialog() as AlertDialog
            cancelled.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf("rhythm & blues"), chosen)
        }
    }

    class TestActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.DarkTheme)
            super.onCreate(savedInstanceState)
        }
    }
}
