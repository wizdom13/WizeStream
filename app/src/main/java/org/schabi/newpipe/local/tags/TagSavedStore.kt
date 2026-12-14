/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.Context
import java.security.MessageDigest
import org.json.JSONObject
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry
import org.schabi.newpipe.local.history.IncognitoMode

/** Explicit user choices are durable independently of the disposable observation index. */
internal object TagSavedStore {
    private const val FILE = "tag_discovery_saved"
    private const val MAX_SAVED = 200
    private val lock = Any()

    data class Saved(val key: String, val label: String, val favorite: Boolean, val followed: Boolean)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun key(scope: TagScope): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((scope.serviceKey + "\n" + scope.instanceKey).toByteArray())
            .joinToString("") { "%02x".format(it) }
        return scope.profileId + ":" + digest
    }

    fun read(context: Context, scope: TagScope): List<Saved> = synchronized(lock) {
        if (!scope.isCurrent(context) || IncognitoMode.isEnabled(context)) return emptyList()
        readStored(context, scope).values.sortedBy { it.key }
    }

    private fun readStored(context: Context, scope: TagScope): Map<String, Saved> = try {
        val json = JSONObject(prefs(context).getString(key(scope), "{}") ?: "{}")
        val result = LinkedHashMap<String, Saved>()
        for (id in json.keys().asSequence().take(MAX_SAVED)) {
            val item = json.getJSONObject(id)
            val label = TagText.label(item.getString("label")) ?: continue
            if (TagText.key(label) != id) continue
            val favorite = item.optBoolean("favorite")
            val followed = item.optBoolean("followed")
            if (favorite || followed) result[id] = Saved(id, label, favorite, followed)
        }
        result
    } catch (_: Exception) {
        emptyMap()
    }

    fun toggle(context: Context, scope: TagScope, label: String, favorite: Boolean): Boolean = synchronized(lock) {
        val ticket = IncognitoMode.capturePublicSession(context)
        if (!scope.isCurrent(context) || ticket < 0) return false
        val validLabel = TagText.label(label) ?: return false
        val id = TagText.key(validLabel) ?: return false
        val values = readStored(context, scope).toMutableMap()
        val before = values[id] ?: Saved(id, validLabel, false, false)
        val after = if (favorite) before.copy(favorite = !before.favorite) else before.copy(followed = !before.followed)
        if (!after.favorite && !after.followed) {
            values.remove(id)
        } else {
            if (id !in values && values.size >= MAX_SAVED) return false
            values[id] = after
        }
        val json = JSONObject()
        for ((tag, entry) in values) {
            json.put(tag, JSONObject().put("label", entry.label).put("favorite", entry.favorite).put("followed", entry.followed))
        }
        if (!scope.isCurrent(context) || !IncognitoMode.isPublicSessionCurrent(context, ticket)) return false
        prefs(context).edit().putString(key(scope), json.toString()).commit()
    }

    // Provider IDs are opaque and cannot be reconstructed from old observation labels.
    // Keep the old favorite/followed records unchanged and use an independent namespace.
    private fun providerKey(scope: TagScope): String = key(scope) + ":provider"

    private fun readProviderStored(context: Context, scope: TagScope): List<TagCatalogEntry> = try {
        val json = JSONObject(prefs(context).getString(providerKey(scope), "{}") ?: "{}")
        json.keys().asSequence().take(MAX_SAVED).mapNotNull { id ->
            runCatching { TagCatalogEntry(id, json.getString(id), null) }.getOrNull()
        }.toList()
    } catch (_: Exception) {
        emptyList()
    }

    fun providerFavorites(context: Context, scope: TagScope): List<TagCatalogEntry> = synchronized(lock) {
        if (!scope.isCurrent(context) || IncognitoMode.isEnabled(context)) return emptyList()
        readProviderStored(context, scope)
    }

    fun addProviderFavorites(context: Context, scope: TagScope, tags: List<TagCatalogEntry>): Boolean = changeProviderFavorites(context, scope) { existing ->
        (existing + tags).associateBy { it.id }.values.toList()
    }

    fun removeProviderFavorite(context: Context, scope: TagScope, id: String): Boolean = changeProviderFavorites(context, scope) { existing ->
        existing.filterNot { it.id == id }
    }

    private fun changeProviderFavorites(
        context: Context,
        scope: TagScope,
        update: (List<TagCatalogEntry>) -> List<TagCatalogEntry>
    ): Boolean = synchronized(lock) {
        val ticket = IncognitoMode.capturePublicSession(context)
        if (ticket < 0 || !scope.isCurrent(context)) return false
        val values = update(readProviderStored(context, scope))
        if (values.size > MAX_SAVED) return false
        val json = JSONObject()
        values.forEach { json.put(it.id, it.label) }
        if (!scope.isCurrent(context) || !IncognitoMode.isPublicSessionCurrent(context, ticket)) return false
        prefs(context).edit().putString(providerKey(scope), json.toString()).commit()
    }

    fun forgetProfile(context: Context, profile: String) = synchronized(lock) {
        val prefs = prefs(context)
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith("$profile:") }.forEach { edit.remove(it) }
        check(edit.commit()) { "Unable to clear saved tags for deleted profile" }
    }
}
