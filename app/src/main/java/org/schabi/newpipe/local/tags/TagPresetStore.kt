/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.Context
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/** Device-local, explicitly saved presets; never save a live private query. */
internal object TagPresetStore {
    private const val FILE = "tag_discovery_presets"
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun key(scope: TagScope): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((scope.serviceKey + "\n" + scope.instanceKey).toByteArray())
            .joinToString("") { "%02x".format(it) }
        return scope.profileId + ":" + digest
    }

    fun read(context: Context, scope: TagScope): Map<String, TagBrowseSpec> = try {
        val json = JSONObject(prefs(context).getString(key(scope), "{}") ?: "{}")
        val result = LinkedHashMap<String, TagBrowseSpec>()
        for (name in json.keys().asSequence().take(10)) {
            val item = json.getJSONObject(name)
            val raw = item.getJSONObject("facets")
            val facets = TagFacet.entries.mapNotNull { facet ->
                val options = raw.optJSONArray(facet.name) ?: return@mapNotNull null
                facet to (0 until minOf(options.length(), 8)).map { index ->
                    if (options.isNull(index)) null else options.getString(index)
                }.toSet()
            }.toMap()
            result[name] = TagBrowseSpec(
                item.getString("query"),
                facets,
                if (item.isNull("from")) null else item.getLong("from"),
                if (item.isNull("until")) null else item.getLong("until"),
                item.getBoolean("unknown"),
                TagSort.valueOf(item.getString("sort")),
                if (item.isNull("durationFrom")) null else item.getLong("durationFrom"),
                if (item.isNull("durationThrough")) null else item.getLong("durationThrough"),
                item.optBoolean("unknownDuration")
            )
        }
        result
    } catch (_: Exception) {
        emptyMap()
    }

    fun save(context: Context, scope: TagScope, name: String, spec: TagBrowseSpec): Boolean {
        if (!scope.isCurrent(context) || !TagAccessPolicy.permits(context)) return false
        val label = TagText.label(name)?.takeIf { it.length <= 40 } ?: return false
        val values = read(context, scope).toMutableMap()
        if (label !in values && values.size >= 10) return false
        values[label] = spec
        return write(context, scope, values)
    }

    fun delete(context: Context, scope: TagScope, name: String): Boolean {
        if (!scope.isCurrent(context) || !TagAccessPolicy.permits(context)) return false
        val values = read(context, scope).toMutableMap()
        values.remove(name)
        return write(context, scope, values)
    }

    private fun write(context: Context, scope: TagScope, values: Map<String, TagBrowseSpec>): Boolean {
        val json = JSONObject()
        for ((name, spec) in values) {
            val facets = JSONObject()
            for ((facet, selections) in spec.facets) facets.put(facet.name, JSONArray(selections.map { it ?: JSONObject.NULL }))
            json.put(
                name,
                JSONObject().put("query", spec.query).put("facets", facets)
                    .put("from", spec.publicationFrom ?: JSONObject.NULL)
                    .put("until", spec.publicationUntil ?: JSONObject.NULL)
                    .put("unknown", spec.unknownPublication).put("sort", spec.sort.name)
                    .put("durationFrom", spec.durationFrom ?: JSONObject.NULL)
                    .put("durationThrough", spec.durationThrough ?: JSONObject.NULL)
                    .put("unknownDuration", spec.unknownDuration)
            )
        }
        return prefs(context).edit().putString(key(scope), json.toString()).commit()
    }

    fun forgetProfile(context: Context, profile: String) {
        val prefs = prefs(context)
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith("$profile:") }.forEach { edit.remove(it) }
        check(edit.commit()) { "Unable to clear tag presets for deleted profile" }
    }
}
