/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.plugin.PluginInstallPolicy
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

/**
 * Profile-specific browsing choices. The extractor registry, saved content, incoming links and
 * background subscription/download work deliberately retain access to hidden providers.
 */
object ServiceVisibility {
    const val YOUTUBE_MUSIC_KEY = "mode:youtube_music"
    private const val PREFIX = "service_visibility_"
    private val lock = Any()

    data class Entry(
        val key: String,
        val serviceId: Int,
        val name: String,
        val isPlugin: Boolean = false,
        val isVisible: Boolean = true,
        val isAvailable: Boolean = true,
        val isNew: Boolean = false,
        val isYoutubeMusic: Boolean = false
    )

    enum class ChangeResult { APPLIED, LAST_VISIBLE, UNAVAILABLE, ACCESS_DENIED, PROFILE_CHANGED }

    @JvmStatic
    fun keyForService(serviceId: Int): String = PluginManager.getLoadedManifest(serviceId)?.let {
        pluginKey(it.pluginId)
    } ?: "service:$serviceId"

    private fun pluginKey(pluginId: String) = "plugin:$pluginId"
    private fun preferenceKey(profileId: String, suffix: String) = "$PREFIX${profileId}_$suffix"
    private fun preferences(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)

    private fun read(preferences: SharedPreferences, profileId: String) = ServiceVisibilityState(
        preferences.getStringSet(preferenceKey(profileId, "enabled"), null)?.toSet(),
        preferences.getStringSet(preferenceKey(profileId, "known"), emptySet()).orEmpty().toSet()
    )

    private fun write(preferences: SharedPreferences, profileId: String, state: ServiceVisibilityState) {
        preferences.edit()
            .putStringSet(preferenceKey(profileId, "enabled"), state.enabled)
            .putStringSet(preferenceKey(profileId, "known"), state.known)
            .apply()
    }

    @JvmStatic
    @JvmOverloads
    fun getEntries(context: Context, profileId: String = ProfileManager.getActiveProfileId(context)): List<Entry> = synchronized(lock) {
        val entries = catalog(context, profileId)
        val state = read(preferences(context), profileId)
        val selected = state.selectedKeys(entries.map { it.key }, entries.filter { it.isAvailable }.mapTo(mutableSetOf()) { it.key })
        entries.map { entry ->
            entry.copy(
                isVisible = entry.key in selected,
                isNew = state.isCustomized && entry.key !in state.known
            )
        }
    }

    private fun catalog(context: Context, profileId: String): List<Entry> = buildList {
        for (service in ServiceList.builtIn()) {
            add(Entry(keyForService(service.serviceId), service.serviceId, service.serviceInfo.name))
            if (service.serviceId == ServiceList.YouTube.serviceId) {
                add(Entry(YOUTUBE_MUSIC_KEY, service.serviceId, context.getString(R.string.youtube_music), isYoutubeMusic = true))
            }
        }
        val services = ServiceList.all().associateBy { it.serviceId }
        val pluginsAvailable = PluginManager.isEnabled(context) && PluginManager.loadedProfileId == profileId
        for (plugin in PluginManager.getInstalled(context)) {
            val id = PluginInstallPolicy.serviceId(plugin.pluginId)
            val loaded = PluginManager.getLoadedManifest(id)?.takeIf { it.pluginId == plugin.pluginId }
            val service = services[id]?.takeIf { loaded != null }
            add(
                Entry(
                    pluginKey(plugin.pluginId),
                    id,
                    service?.serviceInfo?.name ?: plugin.name,
                    isPlugin = true,
                    isAvailable = pluginsAvailable && service != null
                )
            )
        }
    }

    /** Ordinary provider rows; YouTube Music has its own independently stored mode key. */
    @JvmStatic
    fun isVisible(context: Context, serviceId: Int): Boolean = getEntries(context).any {
        it.serviceId == serviceId && !it.isYoutubeMusic && it.isAvailable && it.isVisible
    }

    @JvmStatic
    fun isYoutubeMusicVisible(context: Context): Boolean = getEntries(context).any {
        it.isYoutubeMusic && it.isAvailable && it.isVisible
    }

    /** Mode-aware consumers can still access YouTube when only its Music entry is visible. */
    @JvmStatic
    fun visibleServices(context: Context): List<StreamingService> {
        val ids = getEntries(context).filter { it.isVisible && it.isAvailable }.mapTo(mutableSetOf()) { it.serviceId }
        return ServiceList.all().filter { it.serviceId in ids }
    }

    @JvmStatic
    fun setVisible(context: Context, profileId: String, key: String, visible: Boolean): ChangeResult = synchronized(lock) {
        canChange(context, profileId)?.let { return@synchronized it }
        val entries = catalog(context, profileId)
        if (entries.none { it.key == key && it.isAvailable }) return@synchronized ChangeResult.UNAVAILABLE
        val preferences = preferences(context)
        val state = read(preferences, profileId)
        val updated = state.change(
            key,
            visible,
            entries.map { it.key },
            entries.filter { it.isAvailable }.mapTo(mutableSetOf()) { it.key }
        ) ?: return@synchronized ChangeResult.LAST_VISIBLE
        write(preferences, profileId, updated)
        reconcileSelection(context)
        ChangeResult.APPLIED
    }

    @JvmStatic
    fun showAll(context: Context, profileId: String): ChangeResult = synchronized(lock) {
        canChange(context, profileId)?.let { return@synchronized it }
        val preferences = preferences(context)
        write(preferences, profileId, read(preferences, profileId).showAll(catalog(context, profileId).map { it.key }))
        reconcileSelection(context)
        ChangeResult.APPLIED
    }

    private fun canChange(context: Context, profileId: String): ChangeResult? = when {
        ProfileManager.getActiveProfileId(context) != profileId || ProfileManager.getProfile(context, profileId) == null -> ChangeResult.PROFILE_CHANGED
        KidsMode.requiresParentAccess(context) -> ChangeResult.ACCESS_DENIED
        else -> null
    }

    /**
     * Called after a user-requested install succeeds, with the profile captured before scheduling.
     * Updates/reinstalls preserve prior decisions; an install cannot customize other profiles.
     */
    fun onPluginInstalled(context: Context, profileId: String, pluginId: String) = synchronized(lock) {
        if (ProfileManager.getProfile(context, profileId) == null) return@synchronized
        val preferences = preferences(context)
        val state = read(preferences, profileId)
        val updated = state.installedPlugin(pluginKey(pluginId))
        if (updated != state) write(preferences, profileId, updated)
    }

    /** Repair only the browsing preference; never release the player or change a saved URL. */
    @JvmStatic
    fun reconcileSelection(context: Context): Boolean = synchronized(lock) {
        val visible = getEntries(context).filter { it.isAvailable && it.isVisible }
        val preferences = preferences(context)
        val selected = preferences.getString(context.getString(R.string.current_service_key), context.getString(R.string.default_service_value))
        if (visible.any { if (it.isYoutubeMusic) selected == ServiceHelper.YOUTUBE_MUSIC_MODE else selected == it.name }) {
            return@synchronized false
        }
        val fallback = visible.firstOrNull() ?: return@synchronized false
        if (fallback.isYoutubeMusic) ServiceHelper.setYoutubeMusicMode(context) else ServiceHelper.setSelectedServiceId(context, fallback.serviceId)
        true
    }

    @JvmStatic
    fun clearProfile(context: Context, profileId: String) = synchronized(lock) {
        preferences(context).edit()
            .remove(preferenceKey(profileId, "enabled"))
            .remove(preferenceKey(profileId, "known"))
            .apply()
    }
}
