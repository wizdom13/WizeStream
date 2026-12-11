/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

/** Explicit device-local choices, independent of media availability and provider identities. */
internal data class LocalFileLike(
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val isVideo: Boolean,
    val addedAt: Long,
    val savedAt: Long
) {
    fun matches(item: LocalMediaItem): Boolean = uri == item.contentUri &&
        (addedAt <= 0 || item.addedAtSeconds <= 0 || addedAt == item.addedAtSeconds)
}

internal object LocalFileLikesStore {
    const val FILE = "local_file_likes"
    const val MAX_LIKES = 1000
    private val lock = Any()

    fun preferences(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun allowed(context: Context, owner: String): Boolean = !IncognitoMode.isEnabled(context) &&
        ProfileManager.getActiveProfileId(context) == owner &&
        !ProfileManager.isProfileSyncTombstoned(context, owner)

    fun read(context: Context, owner: String): List<LocalFileLike> = synchronized(lock) {
        if (!allowed(context, owner)) return emptyList()
        runCatching { decode(preferences(context), owner).values.sortedByDescending { it.savedAt } }.getOrDefault(emptyList())
    }

    private fun decode(prefs: SharedPreferences, owner: String): Map<String, LocalFileLike> {
        val json = JSONObject(prefs.getString(owner, "{}") ?: "{}")
        require(json.length() <= MAX_LIKES)
        val values = LinkedHashMap<String, LocalFileLike>()
        for (uri in json.keys()) {
            require(validUri(uri))
            val row = json.getJSONObject(uri)
            values[uri] = LocalFileLike(
                uri,
                row.getString("title").take(512),
                row.getString("artist").take(256),
                row.getString("album").take(256),
                row.getBoolean("video"),
                row.getLong("addedAt"),
                row.getLong("savedAt")
            )
        }
        return values
    }

    fun set(context: Context, owner: String, item: LocalMediaItem, liked: Boolean, ticket: Long): Boolean = synchronized(lock) {
        if (!allowed(context, owner) || !IncognitoMode.isPublicSessionCurrent(context, ticket) || !validUri(item.contentUri)) return false
        runCatching {
            val prefs = preferences(context)
            val values = decode(prefs, owner).toMutableMap()
            if (liked) {
                if (item.contentUri !in values && values.size >= MAX_LIKES) return false
                values[item.contentUri] = LocalFileLike(
                    item.contentUri,
                    item.title.take(512),
                    item.artist.take(256),
                    item.album.take(256),
                    item.isVideo,
                    item.addedAtSeconds,
                    System.currentTimeMillis()
                )
            } else {
                values.remove(item.contentUri)
            }
            write(context, owner, prefs, values, ticket)
        }.getOrDefault(false)
    }

    fun remove(context: Context, owner: String, uri: String, ticket: Long): Boolean = synchronized(lock) {
        if (!allowed(context, owner) || !IncognitoMode.isPublicSessionCurrent(context, ticket)) return false
        runCatching {
            val prefs = preferences(context)
            val values = decode(prefs, owner).toMutableMap()
            values.remove(uri)
            write(context, owner, prefs, values, ticket)
        }.getOrDefault(false)
    }

    private fun write(context: Context, owner: String, prefs: SharedPreferences, values: Map<String, LocalFileLike>, ticket: Long): Boolean {
        val json = JSONObject()
        for ((uri, row) in values) {
            json.put(
                uri,
                JSONObject().put("title", row.title).put("artist", row.artist).put("album", row.album)
                    .put("video", row.isVideo).put("addedAt", row.addedAt).put("savedAt", row.savedAt)
            )
        }
        if (!allowed(context, owner) || !IncognitoMode.isPublicSessionCurrent(context, ticket)) return false
        return prefs.edit().putString(owner, json.toString()).commit()
    }

    private fun validUri(value: String): Boolean = value.length in 1..4096 && value.none(Char::isISOControl) &&
        (value.startsWith("content://") || value.startsWith("file://"))

    fun forgetProfile(context: Context, owner: String) = synchronized(lock) {
        check(preferences(context).edit().remove(owner).commit()) { "Could not clear deleted profile local likes" }
    }
}
