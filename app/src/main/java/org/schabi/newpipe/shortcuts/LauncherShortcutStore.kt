/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.shortcuts

import android.content.Context
import org.json.JSONObject

internal data class StoredLauncherShortcut(val profileId: String, val target: LauncherShortcutTarget)

/** Station URLs and private library identities stay in application storage, outside launcher intents. */
internal class LauncherShortcutStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun read(id: String): StoredLauncherShortcut? {
        if (!ID.matches(id)) return null
        return decode(preferences.getString(id, null))?.takeIf { it.target.id(it.profileId) == id }
    }

    fun raw(id: String): String? = preferences.getString(id, null)

    fun save(profileId: String, target: LauncherShortcutTarget): Boolean {
        if (!target.isValid()) return false
        val json = JSONObject().put("version", 1).put("profile", profileId).put("target", target.json()).toString()
        if (json.length > MAX_RECORD_CHARS) return false
        return preferences.edit().putString(target.id(profileId), json).commit()
    }

    fun restore(id: String, previous: String?) {
        preferences.edit().apply { if (previous == null) remove(id) else putString(id, previous) }.commit()
    }

    fun forgetProfile(profileId: String) {
        val editor = preferences.edit()
        preferences.all.forEach { (id, value) ->
            if (decode(value as? String)?.profileId == profileId) editor.remove(id)
        }
        editor.apply()
    }

    /** A replacement database can reuse playlist row IDs; retain rollback until import commits. */
    fun invalidateLocalPlaylists(): Runnable {
        val previous = preferences.all.filterValues {
            decode(it as? String)?.target?.kind == LauncherShortcutTarget.Kind.LOCAL_PLAYLIST
        }
        val rollback = Runnable {
            val editor = preferences.edit()
            previous.forEach { (id, value) -> editor.putString(id, value as String) }
            check(editor.commit()) { "Could not restore local playlist shortcuts" }
        }
        val editor = preferences.edit()
        previous.keys.forEach(editor::remove)
        if (!editor.commit()) {
            rollback.run()
            error("Could not invalidate local playlist shortcuts")
        }
        return rollback
    }

    private fun decode(raw: String?): StoredLauncherShortcut? {
        if (raw == null || raw.length > MAX_RECORD_CHARS) return null
        return runCatching {
            val json = JSONObject(raw)
            if (json.getInt("version") != 1) return null
            val profile = json.getString("profile").takeIf { it.isNotBlank() && it.length <= 128 } ?: return null
            val target = LauncherShortcutTarget.parse(json.getJSONObject("target")) ?: return null
            StoredLauncherShortcut(profile, target)
        }.getOrNull()
    }

    companion object {
        const val PREFERENCES = "launcher_shortcuts"
        private const val MAX_RECORD_CHARS = 48_000
        private val ID = Regex("[a-f0-9]{64}")
    }
}
