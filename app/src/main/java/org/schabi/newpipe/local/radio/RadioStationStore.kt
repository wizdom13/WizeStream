/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.content.Context
import androidx.core.content.edit
import java.io.IOException
import java.io.InputStream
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
        // A playback queue or directory result may predate a saved rename/reorder.
        if (current.any { it.url == station.url } == favorite) return true
        val next = if (favorite) current + station else current.filterNot { it.url == station.url }
        val saved = writeOwned(next)
        if (saved && !favorite) {
            runCatching { RadioArtworkFiles(app, profileId).remove(station.url) }
        }
        saved
    }

    /** A single profile-owned write; existing saved names, artwork and manual order are retained. */
    fun setFavorites(stations: List<RadioStation>, favorite: Boolean): Boolean = synchronized(lock) {
        if (!ownsActiveProfile()) return false
        val current = read()
        val urls = stations.mapTo(hashSetOf()) { it.url }
        val next = if (favorite) {
            val existing = current.mapTo(hashSetOf()) { it.url }
            val added = stations.map { station ->
                val url = secureRadioUrl(station.url) ?: throw IOException("Unsupported station URL")
                if (station.name.isBlank()) throw IOException("Missing station name")
                station.copy(url = url)
            }.filter { existing.add(it.url) }
            if (current.size + added.size > RadioPlaylistFiles.MAX_STATIONS) throw TvPlaylistLimitException()
            current + added
        } else {
            current.filterNot { it.url in urls }
        }
        if (next == current) return true
        val saved = writeOwned(next)
        if (saved && !favorite) {
            val artwork = RadioArtworkFiles(app, profileId)
            current.filter { it.url in urls }.forEach { runCatching { artwork.remove(it.url) } }
        }
        saved
    }

    /** Apply only edited fields to the latest record, keeping its identity and current position. Run off the UI thread. */
    fun editMetadata(url: String, change: RadioStationMetadataChange): Boolean = synchronized(lock) {
        if (!ownsActiveProfile()) return false
        val current = read()
        val index = current.indexOfFirst { it.url == url }
        val station = current.getOrNull(index)?.takeIf { it.canEditSavedMetadata } ?: return false
        val name = change.name?.trim()?.also { require(it.isNotEmpty()) { "Missing station name" } } ?: station.name
        val logo = if (change.logo == null) {
            station.logoUrl
        } else {
            change.logo.url?.trim()?.takeIf { it.isNotEmpty() }?.let {
                requireNotNull(secureRadioUrl(it)) { "Unsupported station logo URL" }
            }
        }
        val updated = station.copy(name = name, logoUrl = logo)
        if (updated == station) return true
        writeOwned(current.toMutableList().apply { set(index, updated) })
    }

    /** Device-local artwork belongs to the captured profile and a still-saved station. */
    fun replaceArtwork(url: String, input: InputStream): Boolean = synchronized(lock) {
        if (!ownsActiveProfile() || read().none { it.url == url && it.canEditSavedMetadata }) return false
        RadioArtworkFiles(app, profileId).replace(url, input, ::ownsActiveProfile)
        true
    }

    fun removeArtwork(url: String): Boolean = synchronized(lock) {
        if (!ownsActiveProfile() || read().none { it.url == url && it.canEditSavedMetadata }) return false
        RadioArtworkFiles(app, profileId).remove(url)
        true
    }

    /** Move relative to the latest manual order, never to stale adapter positions or station copies. */
    fun move(url: String, direction: RadioStationMove): Boolean = synchronized(lock) {
        if (!ownsActiveProfile()) return false
        val current = read()
        val index = current.indexOfFirst { it.url == url }
        if (index < 0) return false
        val destination = index + direction.offset
        if (destination !in current.indices) return true
        writeOwned(current.toMutableList().apply { add(destination, removeAt(index)) })
    }

    fun sortOrder(): RadioSavedSortOrder = RadioSavedSortOrder.entries.firstOrNull {
        it.name == preferences.getString("$profileId.sortOrder", null)
    } ?: RadioSavedSortOrder.MANUAL

    /** Presentation only: the profile's station array remains in manual order. */
    fun setSortOrder(order: RadioSavedSortOrder): Boolean = synchronized(lock) {
        if (!ownsActiveProfile()) return false
        preferences.edit { putString("$profileId.sortOrder", order.name) }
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
            if (!writeOwned(current + added)) return null
        }
        RadioStationImportResult(added.size, stations.size - added.size)
    }

    private fun ownsActiveProfile(): Boolean = ProfileManager.getActiveProfileId(app) == profileId &&
        ProfileManager.getProfile(app, profileId) != null

    private fun writeOwned(stations: List<RadioStation>): Boolean {
        val json = JSONArray().apply { stations.forEach { put(it.json()) } }.toString()
        if (!ownsActiveProfile()) return false
        val previous = preferences.getString(profileId, null)
        if (!preferences.edit().putString(profileId, json).commit()) {
            // SharedPreferences updates memory before reporting a failed disk write.
            preferences.edit { if (previous == null) remove(profileId) else putString(profileId, previous) }
            throw IOException("Could not save stations")
        }
        return true
    }

    fun delete(): Unit = synchronized(lock) {
        RadioArtworkFiles(app, profileId).delete()
        check(preferences.edit().remove(profileId).remove("$profileId.sortOrder").commit()) {
            "Unable to delete saved radio stations"
        }
    }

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
