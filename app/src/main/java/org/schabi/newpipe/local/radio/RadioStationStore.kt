/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.content.Context
import androidx.core.content.edit
import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.schabi.newpipe.local.tv.TvPlaylistLimitException
import org.schabi.newpipe.profiles.ProfileManager

internal data class RadioStationImportResult(val added: Int, val existing: Int)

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

    /** Append once against the latest saved list; existing stations retain their metadata and order. Run off the UI thread. */
    fun appendImported(stations: List<RadioStation>): RadioStationImportResult? = synchronized(lock) {
        if (!ownsActiveProfile()) return null
        if (stations.size > RadioPlaylistFiles.MAX_STATIONS) throw TvPlaylistLimitException()
        val current = read()
        val urls = current.mapTo(hashSetOf()) { it.url }
        val added = stations.map { station ->
            val url = secureRadioUrl(station.url) ?: throw IOException("Unsupported station URL")
            if (station.name.isBlank()) throw IOException("Missing station name")
            station.copy(url = url)
        }.filter { urls.add(it.url) }
        if (added.isNotEmpty() && current.size + added.size > RadioPlaylistFiles.MAX_STATIONS) throw TvPlaylistLimitException()
        if (!ownsActiveProfile()) return null
        if (added.isNotEmpty()) {
            val json = JSONArray().apply { (current + added).forEach { put(it.json()) } }.toString()
            if (!ownsActiveProfile()) return null
            val previous = preferences.getString(profileId, null)
            if (!preferences.edit().putString(profileId, json).commit()) {
                // SharedPreferences updates memory before reporting a failed disk write.
                preferences.edit { if (previous == null) remove(profileId) else putString(profileId, previous) }
                throw IOException("Could not save stations")
            }
        }
        RadioStationImportResult(added.size, stations.size - added.size)
    }

    private fun ownsActiveProfile(): Boolean = ProfileManager.getActiveProfileId(app) == profileId &&
        ProfileManager.getProfile(app, profileId) != null

    fun delete(): Unit = synchronized(lock) { preferences.edit { remove(profileId) } }

    /** Full restore owns the profile selection; it also restores inactive profiles. */
    internal fun hasStoredLibrary(): Boolean = synchronized(lock) { preferences.contains(profileId) }

    internal fun backupJson(): String? = synchronized(lock) { preferences.getString(profileId, null) }

    internal fun replaceFromBackup(stations: List<RadioStation>?): Unit = synchronized(lock) {
        val previous = preferences.getString(profileId, null)
        val editor = preferences.edit()
        if (stations == null) editor.remove(profileId) else editor.putString(profileId, JSONArray().apply { stations.forEach { put(it.json()) } }.toString())
        if (!editor.commit()) {
            preferences.edit { if (previous == null) remove(profileId) else putString(profileId, previous) }
            throw IOException("Could not restore saved radio stations")
        }
    }

    companion object {
        const val PREFERENCES = "live_radio_stations"
        private val lock = Any()
    }
}
