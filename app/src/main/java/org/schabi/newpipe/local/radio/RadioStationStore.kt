/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONException
import org.schabi.newpipe.profiles.ProfileManager

/** Both directory and playback favorites update the same profile's latest saved stations. */
internal class RadioStationStore(context: Context, private val profileId: String) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun read(): List<RadioStation> = synchronized(lock) {
        try {
            val json = JSONArray(preferences.getString(profileId, "[]"))
            (0 until json.length()).mapNotNull { json.optJSONObject(it)?.let(RadioStation::fromJson) }
        } catch (_: JSONException) {
            emptyList()
        }
    }

    fun setFavorite(station: RadioStation, favorite: Boolean): Boolean = synchronized(lock) {
        if (ProfileManager.getActiveProfileId(app) != profileId || ProfileManager.getProfile(app, profileId) == null) return false
        val current = read()
        val next = current.filterNot { it.url == station.url }.let { if (favorite) it + station else it }
        preferences.edit { putString(profileId, JSONArray().apply { next.forEach { put(it.json()) } }.toString()) }
        true
    }

    fun delete(): Unit = synchronized(lock) { preferences.edit { remove(profileId) } }

    companion object {
        const val PREFERENCES = "live_radio_stations"
        private val lock = Any()
    }
}
