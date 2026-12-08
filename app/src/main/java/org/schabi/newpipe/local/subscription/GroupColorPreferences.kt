/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.core.BackpressureStrategy
import io.reactivex.rxjava3.core.Flowable
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

/** Device-local presentation only; group identity, order, and sync records are unchanged. */
internal class GroupColorPreferences(context: Context, private val profileId: String) {
    private val app = context.applicationContext
    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)
    private val prefix = prefix(profileId)

    fun get(groupId: Long): Int? = if (groupId > 0) {
        runCatching { prefs.getInt(prefix + groupId, 0) }.getOrNull()?.takeIf { it ushr 24 == 255 }
    } else {
        null
    }

    private fun snapshot(): Map<Long, Int> = prefs.all.mapNotNull { (key, value) ->
        if (!key.startsWith(prefix) || value !is Int || value ushr 24 != 255) return@mapNotNull null
        val id = key.removePrefix(prefix).toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
        id to value
    }.toMap()

    /** The caller verifies group membership on a worker before writing a confirmed draft. */
    fun set(groupId: Long, color: Int?): Boolean {
        if (groupId <= 0 || color != null && color ushr 24 != 255 ||
            ProfileManager.getActiveProfileId(app) != profileId ||
            ProfileManager.getProfile(app, profileId) == null ||
            KidsMode.requiresParentAccess(app)
        ) {
            return false
        }
        if (color == null) {
            forget(groupId)
        } else {
            prefs.edit().putInt(prefix + groupId, color).apply()
        }
        return true
    }

    fun forget(groupId: Long) {
        prefs.edit().remove(prefix + groupId).apply()
    }

    fun observe(): Flowable<Map<Long, Int>> = Flowable.create<Map<Long, Int>>({ emitter ->
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key.startsWith(prefix)) emitter.onNext(snapshot())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        emitter.setCancellable { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        emitter.onNext(snapshot())
    }, BackpressureStrategy.LATEST).distinctUntilChanged()

    companion object {
        private fun prefix(profileId: String) = "group_accent_color_$profileId:"

        fun clearProfile(context: Context, profileId: String) {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
            val editor = prefs.edit()
            prefs.all.keys.filter { it.startsWith(prefix(profileId)) }.forEach(editor::remove)
            editor.apply()
        }
    }
}
