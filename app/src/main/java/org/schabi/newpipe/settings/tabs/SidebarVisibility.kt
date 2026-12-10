/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import android.content.Context
import android.view.Menu
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.ServiceVisibility

/** Presentation preferences only; never grant access to an unavailable service or destination. */
object SidebarVisibility {
    private const val PREFIX = "sidebar_hidden_"
    private const val MAX_KEYS = 512
    private const val MAX_KEY_LENGTH = 512
    private val lock = Any()

    private fun preferences(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)

    internal fun hidden(context: Context, profileId: String): Set<String> = synchronized(lock) {
        runCatching {
            preferences(context).getStringSet(PREFIX + profileId, emptySet()).orEmpty()
                .filter(::validKey).take(MAX_KEYS).toSet()
        }.getOrDefault(emptySet())
    }

    private fun validKey(key: String) = key.isNotEmpty() && key.length <= MAX_KEY_LENGTH

    /** Stable provider ID plus exact kiosk ID, independent of menu ordering and translated labels. */
    @JvmStatic
    fun kioskKey(serviceId: Int, kioskId: String): String? {
        val provider = ServiceVisibility.keyForService(serviceId)
        return "kiosk:${provider.length}:$provider:$kioskId".takeIf(::validKey)
    }

    internal fun updateHidden(previous: Set<String>, choices: Map<String, Boolean>): Set<String> = previous.toMutableSet().apply {
        for ((key, visible) in choices) {
            if (!validKey(key)) continue
            if (visible) {
                remove(key)
            } else if (size < MAX_KEYS) {
                add(key)
            }
        }
    }

    private fun allowed(context: Context, profileId: String) = ProfileManager.getActiveProfileId(context) == profileId &&
        ProfileManager.getProfile(context, profileId) != null &&
        !KidsMode.requiresParentAccess(context)

    internal fun serviceSectionsEnabled(context: Context): Boolean =
        DrawerServiceSectionsPolicy.shouldShow(preferences(context), context.getString(R.string.show_service_sections_key))

    internal fun save(
        context: Context,
        profileId: String,
        choices: Map<String, Boolean>,
        showServiceSections: Boolean? = null
    ): Boolean = synchronized(lock) {
        if (!allowed(context, profileId)) return false
        val editor = preferences(context).edit()
            .putStringSet(PREFIX + profileId, updateHidden(hidden(context, profileId), choices))
        // The existing Appearance setting is device-wide; the hidden-item set stays profile-owned.
        if (showServiceSections != null) {
            editor.putBoolean(context.getString(R.string.show_service_sections_key), showServiceSections)
        }
        editor.commit()
    }

    @JvmStatic
    fun clearProfile(context: Context, profileId: String) {
        synchronized(lock) {
            preferences(context).edit().remove(PREFIX + profileId).apply()
        }
    }

    @JvmStatic
    fun apply(context: Context, menu: Menu, keys: Map<Int, String>) {
        val hidden = hidden(context, ProfileManager.getActiveProfileId(context))
        for ((id, key) in keys) {
            menu.findItem(id)?.isVisible = key !in hidden
        }
    }

    @JvmStatic
    fun show(activity: AppCompatActivity, menu: Menu, keys: Map<Int, String>, refresh: Runnable) {
        val profile = ProfileManager.getActiveProfileId(activity)
        if (!allowed(activity, profile)) return
        val service = ServiceHelper.getSelectedServiceId(activity)
        val musicMode = ServiceHelper.isYoutubeMusicMode(activity)
        val provider = ServiceVisibility.keyForService(service)
        val entries = (0 until menu.size()).mapNotNull { index ->
            val item = menu.getItem(index)
            keys[item.itemId]?.let { it to item.title.toString() }
        }.distinctBy { it.first }.take(MAX_KEYS)
        val hidden = hidden(activity, profile)
        val labels = listOf(activity.getString(R.string.show_service_sections_title)) + entries.map { it.second }
        val checked = (listOf(serviceSectionsEnabled(activity)) + entries.map { it.first !in hidden }).toBooleanArray()
        fun current() = !activity.isFinishing && !activity.isDestroyed &&
            allowed(activity, profile) && ServiceHelper.getSelectedServiceId(activity) == service &&
            ServiceHelper.isYoutubeMusicMode(activity) == musicMode &&
            ServiceVisibility.keyForService(service) == provider

        fun applyChoices(choices: Map<String, Boolean>, showServiceSections: Boolean) {
            if (!current()) return
            if (save(activity, profile, choices, showServiceSections)) {
                refresh.run()
            } else {
                Toast.makeText(activity, R.string.sidebar_save_failed, Toast.LENGTH_SHORT).show()
            }
        }

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.sidebar_customize)
            .setMultiChoiceItems(labels.toTypedArray(), checked) { _, index, visible ->
                checked[index] = visible
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.sidebar_show_all) { _, _ ->
                applyChoices((hidden + entries.map { it.first }).associateWith { true }, true)
            }
            .setPositiveButton(R.string.ok) { _, _ ->
                applyChoices(entries.mapIndexed { index, entry -> entry.first to checked[index + 1] }.toMap(), checked[0])
            }.create()
        dialog.show()
    }
}
