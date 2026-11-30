/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.SearchView
import androidx.fragment.app.Fragment
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.KeyboardUtil
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.ServiceVisibility

/** Browsing visibility for the profile that opened this screen; provider data stays intact. */
class ManageServicesFragment : BasePreferenceFragment() {
    private lateinit var profileId: String
    private var query = ""
    private var searchView: SearchView? = null
    private var entries: List<ServiceVisibility.Entry> = emptyList()
    private val servicePreferences = linkedMapOf<String, SwitchPreferenceCompat>()

    override fun onCreate(savedInstanceState: Bundle?) {
        profileId = savedInstanceState?.getString(STATE_PROFILE)
            ?: ProfileManager.getActiveProfileId(requireContext())
        query = savedInstanceState?.getString(STATE_QUERY).orEmpty()
        super.onCreate(savedInstanceState)
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResourceRegistry()
        requirePreference<Preference>(R.string.manage_services_show_all_key).setOnPreferenceClickListener {
            handleChange(ServiceVisibility.showAll(requireContext(), profileId))
            true
        }
        refreshEntries()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val root = inflater.inflate(R.layout.fragment_manage_services, container, false)
        val listContainer = root.findViewById<FrameLayout>(R.id.manage_services_preferences)
        listContainer.addView(super.onCreateView(inflater, listContainer, savedInstanceState))
        searchView = root.findViewById<SearchView>(R.id.manage_services_search).apply {
            setQuery(this@ManageServicesFragment.query, false)
            clearFocus()
            setOnQueryTextListener(object : SearchView.OnQueryTextListener {
                override fun onQueryTextSubmit(query: String?): Boolean {
                    clearFocus()
                    KeyboardUtil.hideKeyboard(requireActivity(), findViewById<EditText>(androidx.appcompat.R.id.search_src_text))
                    return true
                }

                override fun onQueryTextChange(newText: String?): Boolean {
                    this@ManageServicesFragment.query = newText.orEmpty()
                    filterEntries()
                    return true
                }
            })
        }
        return root
    }

    override fun onResume() {
        super.onResume()
        refreshEntries()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_PROFILE, profileId)
        outState.putString(STATE_QUERY, query)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        searchView?.setOnQueryTextListener(null)
        searchView = null
        super.onDestroyView()
    }

    private fun refreshEntries() {
        val context = requireContext()
        entries = ServiceVisibility.getEntries(context, profileId)
        val profileMatches = ProfileManager.getActiveProfileId(context) == profileId
        requirePreference<Preference>(R.string.manage_services_help_key).apply {
            title = ProfileManager.getProfile(context, profileId)?.let {
                getString(R.string.manage_services_profile, ProfileManager.getDisplayName(context, it))
            } ?: getString(R.string.manage_services)
            setSummary(if (profileMatches) R.string.manage_services_help else R.string.manage_services_profile_changed)
        }
        requirePreference<Preference>(R.string.manage_services_show_all_key).isEnabled =
            profileMatches && entries.any { it.isAvailable && !it.isVisible }

        if (servicePreferences.keys.toList() != entries.map { it.key }) {
            rebuildServicePreferences()
        }
        entries.forEach { entry ->
            servicePreferences.getValue(entry.key).apply {
                title = entry.name
                isChecked = entry.isVisible
                isEnabled = profileMatches && entry.isAvailable
                setSummary(
                    when {
                        !entry.isAvailable -> R.string.manage_services_unavailable
                        entry.isNew && !entry.isVisible -> R.string.manage_services_new
                        entry.isVisible -> R.string.manage_services_shown
                        else -> R.string.manage_services_hidden
                    }
                )
            }
        }
        filterEntries()
    }

    private fun rebuildServicePreferences() {
        val builtIns = requirePreference<PreferenceCategory>(R.string.manage_services_built_in_key)
        val plugins = requirePreference<PreferenceCategory>(R.string.manage_services_plugins_key)
        builtIns.removeAll()
        plugins.removeAll()
        servicePreferences.clear()
        entries.forEach { entry ->
            val preference = ServiceSwitchPreference(requireContext()).apply {
                key = "service_visibility_${entry.key}"
                isPersistent = false
                isSingleLineTitle = false
                icon = if (entry.isYoutubeMusic) {
                    AppCompatResources.getDrawable(context, R.drawable.ic_music_note)
                } else {
                    ServiceHelper.getIconDrawable(context, entry.serviceId)
                }
                setOnPreferenceChangeListener { _, value ->
                    handleChange(ServiceVisibility.setVisible(context, profileId, entry.key, value as Boolean))
                    // The policy is authoritative, including when it rejects hiding the last row.
                    false
                }
            }
            servicePreferences[entry.key] = preference
            (if (entry.isPlugin) plugins else builtIns).addPreference(preference)
        }
        if (entries.none { it.isPlugin }) {
            plugins.addPreference(
                Preference(requireContext()).apply {
                    setSummary(R.string.manage_services_no_plugins)
                    isSelectable = false
                    isIconSpaceReserved = false
                }
            )
        }
    }

    private fun filterEntries() {
        val needle = query.trim()
        val matches = entries.filter { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) }
        val matchingKeys = matches.mapTo(mutableSetOf()) { it.key }
        servicePreferences.forEach { (key, preference) -> preference.isVisible = key in matchingKeys }
        requirePreference<PreferenceCategory>(R.string.manage_services_built_in_key).isVisible = matches.any { !it.isPlugin }
        requirePreference<PreferenceCategory>(R.string.manage_services_plugins_key).isVisible =
            matches.any { it.isPlugin } || (needle.isEmpty() && entries.none { it.isPlugin })
        requirePreference<Preference>(R.string.manage_services_empty_key).isVisible = matches.isEmpty()
    }

    private fun handleChange(result: ServiceVisibility.ChangeResult) {
        val message = when (result) {
            ServiceVisibility.ChangeResult.APPLIED -> null
            ServiceVisibility.ChangeResult.LAST_VISIBLE -> R.string.manage_services_last_visible
            ServiceVisibility.ChangeResult.UNAVAILABLE -> R.string.manage_services_unavailable
            ServiceVisibility.ChangeResult.ACCESS_DENIED -> R.string.manage_services_parent_access
            ServiceVisibility.ChangeResult.PROFILE_CHANGED -> R.string.manage_services_profile_changed
        }
        message?.let { Toast.makeText(requireContext(), it, Toast.LENGTH_LONG).show() }
        refreshEntries()
    }

    /** Plugin bitmap dimensions must not enlarge the icon column or the preference row. */
    private class ServiceSwitchPreference(context: Context) : SwitchPreferenceCompat(context) {
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val iconView = holder.findViewById(android.R.id.icon) as? ImageView ?: return
            val size = context.resources.getDimensionPixelSize(R.dimen.settings_service_icon_size)
            iconView.layoutParams = iconView.layoutParams.apply {
                width = size
                height = size
            }
            iconView.scaleType = ImageView.ScaleType.FIT_CENTER
        }
    }

    companion object {
        private const val EXTRA_OPEN_SETTINGS = "org.schabi.newpipe.settings.OPEN_MANAGE_SERVICES"
        private const val STATE_PROFILE = "manage_services_profile"
        private const val STATE_QUERY = "manage_services_query"

        /** Both the drawer shortcut and Settings use SettingsActivity's parent-access gate. */
        @JvmStatic
        fun open(context: Context) {
            val intent = Intent(context, SettingsActivity::class.java).putExtra(EXTRA_OPEN_SETTINGS, true)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }

        @JvmStatic
        fun initialOrDefault(intent: Intent, defaultFragment: Fragment): Fragment = if (intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) ManageServicesFragment() else defaultFragment
    }
}
