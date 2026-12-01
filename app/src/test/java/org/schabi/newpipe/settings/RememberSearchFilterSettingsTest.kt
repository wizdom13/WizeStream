/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.app.Application
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.fragments.list.search.RememberedSearchFilters
import org.schabi.newpipe.fragments.list.search.SearchFilterPresets
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RememberSearchFilterSettingsTest {
    class Host : BasePreferenceFragment() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
                title = "Search"
                addPreference(SwitchPreferenceCompat(context).apply { key = getString(R.string.remember_search_filters_key) })
                addPreference(Preference(context).apply { key = getString(R.string.clear_remembered_search_filters_key) })
            }
        }
    }

    @Test
    fun preferenceToggleAndClearApplyOnlyToTheCurrentProfileAndKeepNamedPresets() {
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        val context = host.get()
        context.setTheme(R.style.LightTheme)
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        host.setup()
        val fragment = Host()
        context.supportFragmentManager.beginTransaction().add(android.R.id.content, fragment).commitNow()
        try {
            val profile = ProfileManager.getActiveProfileId(context)
            RememberSearchFilterSettings.bind(fragment)
            val toggle = fragment.requirePreference<SwitchPreferenceCompat>(R.string.remember_search_filters_key)
            val clear = fragment.requirePreference<Preference>(R.string.clear_remembered_search_filters_key)
            assertFalse(toggle.isChecked)
            assertFalse(toggle.isPersistent)
            assertFalse(clear.isEnabled)
            assertTrue(toggle.callChangeListener(true))
            assertTrue(RememberedSearchFilters.isEnabled(context, profile))
            val service = ServiceList.YouTube
            val store = RememberedSearchFilters(context, profile, service.serviceId, false)
            store.save(service, RememberedSearchFilters.State("videos"))
            val presets = SearchFilterPresets(context, service.serviceId, false)
            val named = SearchFilterPresets.Preset("Videos", "videos", emptyList(), "", "")
            presets.save(named)
            RememberSearchFilterSettings.bind(fragment)
            assertTrue(toggle.isChecked)
            assertTrue(clear.isEnabled)
            clear.onPreferenceClickListener!!.onPreferenceClick(clear)
            assertNull(store.read(service))
            assertEquals(listOf(named), presets.read())
            assertFalse(clear.isEnabled)
            val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
            ProfileManager.setActiveProfile(context, other.id)
            assertFalse(toggle.callChangeListener(true))
            RememberSearchFilterSettings.bind(fragment)
            assertFalse(toggle.isChecked)
            assertTrue(toggle.callChangeListener(true))
            assertTrue(RememberedSearchFilters.isEnabled(context, other.id))
        } finally {
            host.pause().stop().destroy()
        }
    }
}
