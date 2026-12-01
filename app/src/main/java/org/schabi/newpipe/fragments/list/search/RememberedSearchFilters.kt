/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.search

import android.content.Context
import androidx.preference.PreferenceManager
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.search.filter.FilterGroup
import org.schabi.newpipe.extractor.search.filter.FilterItem
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

/** Applied choices only; extractor numeric IDs are resolved afresh from group and item names. */
class RememberedSearchFilters(
    context: Context,
    private val profileId: String,
    private val serviceId: Int,
    private val musicOnly: Boolean
) {
    private val context = context.applicationContext
    private val preferences = PreferenceManager.getDefaultSharedPreferences(this.context)
    private val key = "${valuesPrefix(profileId)}${serviceId}_$musicOnly"

    data class State(
        val content: String = "",
        val sortFilters: List<Int> = emptyList(),
        val after: String = "",
        val before: String = "",
        val order: Int = 0,
        val minimum: Long = 0,
        val maximum: Long = 0,
        val downloadedOnly: Boolean = false
    )

    fun read(service: StreamingService): State? {
        if (!canUse(service)) return null
        return try {
            val raw = preferences.getString(key, null) ?: return null
            if (raw.length > MAX_STORED_LENGTH) return null
            val value = JSONObject(raw)
            if (value.optInt("version") != VERSION) return null
            val catalog = Catalog(service, musicOnly)
            val content = value.optString("content")
            if (!catalog.accepts(content)) return null
            val groups = catalog.groups(content)
            val available = stableIdentifiers(groups)
            val filters = value.optJSONArray("filters") ?: JSONArray()
            val selected = (0 until filters.length()).mapNotNull { index ->
                filters.optJSONObject(index)?.let { available[StableFilter(it.optString("group"), it.optString("item"))] }
            }
            canonical(
                State(content, selected, value.optString("after"), value.optString("before"), value.optInt("order"), value.optLong("minimum"), value.optLong("maximum"), value.optBoolean("downloaded")),
                catalog
            )
        } catch (_: RuntimeException) {
            null
        } catch (_: org.json.JSONException) {
            null
        }
    }

    fun save(service: StreamingService, state: State) {
        if (!canUse(service) || IncognitoMode.isEnabled(preferences)) return
        try {
            val catalog = Catalog(service, musicOnly)
            if (!catalog.accepts(state.content)) return
            val normalized = canonical(state, catalog)
            if (normalized == canonical(State(), catalog)) {
                preferences.edit().remove(key).apply()
                return
            }
            val selected = normalized.sortFilters.toSet()
            val filters = JSONArray()
            stableIdentifiers(catalog.groups(normalized.content)).forEach { (stable, identifier) ->
                if (identifier in selected) filters.put(JSONObject().put("group", stable.group).put("item", stable.item))
            }
            val value = JSONObject().put("version", VERSION).put("content", normalized.content).put("filters", filters)
                .put("after", normalized.after).put("before", normalized.before).put("order", normalized.order)
                .put("minimum", normalized.minimum).put("maximum", normalized.maximum).put("downloaded", normalized.downloadedOnly)
            preferences.edit().putString(key, value.toString()).apply()
        } catch (_: RuntimeException) {
            // A provider with an unavailable filter catalog must not break the applied search.
        } catch (_: org.json.JSONException) {
            // Ignore an invalid provider catalog rather than saving a partially encoded choice.
        }
    }

    private fun canUse(service: StreamingService): Boolean = service.serviceId == serviceId &&
        isEnabled(context, profileId) && ProfileManager.getActiveProfileId(context) == profileId && ProfileManager.getProfile(context, profileId) != null

    private fun canonical(state: State, catalog: Catalog): State {
        val content = state.content.ifEmpty { catalog.defaultContent }
        val selected = state.sortFilters.toMutableSet()
        SearchFilterDialog.normalizeSortFilters(catalog.groups(content), selected, false)
        val dates = if (serviceId == ServiceList.YouTube.serviceId && !musicOnly) {
            try {
                SearchDateRange.query("", state.after, state.before, LocalDate.now())
                state.after.trim() to state.before.trim()
            } catch (_: RuntimeException) {
                "" to ""
            }
        } else {
            "" to ""
        }
        val duration = try {
            SearchResultOrdering.validate(state.order, state.minimum, state.maximum)
            Triple(state.order, state.minimum, state.maximum)
        } catch (_: IllegalArgumentException) {
            Triple(0, 0L, 0L)
        }
        return State(content, selected.toList(), dates.first, dates.second, duration.first, duration.second, duration.third, state.downloadedOnly)
    }

    private class Catalog(service: StreamingService, musicOnly: Boolean) {
        private val factory = service.searchQHFactory
        private val content: List<FilterItem> = if (factory == null) emptyList() else SearchFilterDialog.getContentFilters(service, musicOnly)
        val defaultContent: String get() = content.firstOrNull()?.name.orEmpty()

        fun accepts(value: String): Boolean = value.isEmpty() || content.any { it.name == value }

        fun groups(value: String): List<FilterGroup> {
            val selected = content.firstOrNull { it.name == value.ifEmpty { defaultContent } }
            val filters = if (selected == null) factory?.availableSortFilter else factory?.getContentFilterSortFilterVariant(selected.identifier)
            return filters?.filterGroups?.toList().orEmpty()
        }
    }

    private data class StableFilter(val group: String, val item: String)

    companion object {
        private const val VERSION = 1
        private const val MAX_STORED_LENGTH = 65_536
        private fun enabledKey(profileId: String) = "remember_search_filters_$profileId"
        private fun valuesPrefix(profileId: String) = "remembered_search_filters_${profileId}_"

        fun isEnabled(context: Context, profileId: String): Boolean = PreferenceManager.getDefaultSharedPreferences(context.applicationContext).getBoolean(enabledKey(profileId), false)

        fun setEnabled(context: Context, profileId: String, enabled: Boolean) {
            PreferenceManager.getDefaultSharedPreferences(context.applicationContext).edit().putBoolean(enabledKey(profileId), enabled).apply()
        }

        fun hasRemembered(context: Context, profileId: String): Boolean = PreferenceManager.getDefaultSharedPreferences(context.applicationContext).all.keys.any { it.startsWith(valuesPrefix(profileId)) }

        fun clearRemembered(context: Context, profileId: String) {
            val preferences = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
            val editor = preferences.edit()
            preferences.all.keys.filter { it.startsWith(valuesPrefix(profileId)) }.forEach(editor::remove)
            editor.apply()
        }

        fun clearProfile(context: Context, profileId: String) {
            clearRemembered(context, profileId)
            PreferenceManager.getDefaultSharedPreferences(context.applicationContext).edit().remove(enabledKey(profileId)).apply()
        }

        private fun stableIdentifiers(groups: List<FilterGroup>): Map<StableFilter, Int> = groups.flatMap { group ->
            group.filterItems.map { StableFilter(group.groupName.orEmpty(), it.name) to it.identifier }
        }.groupBy({ it.first }, { it.second }).filterValues { it.distinct().size == 1 }.mapValues { it.value.first() }
    }
}
