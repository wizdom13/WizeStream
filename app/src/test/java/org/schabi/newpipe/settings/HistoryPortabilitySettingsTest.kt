/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.settings.export.HistoryTransferFilter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HistoryPortabilitySettingsTest {
    @Test
    fun pickerCapturesProfileAndFiltersAcrossRecreationAndProfileSwitching() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get().apply { setTheme(R.style.DarkTheme) }
        controller.setup()
        try {
            val profile = ProfileManager.getActiveProfileId(activity)
            var fragment = HistoryPortabilitySettingsFragment()
            activity.supportFragmentManager.beginTransaction().add(android.R.id.content, fragment).commitNow()
            val categories = fragment.findPreference<MultiSelectListPreference>("history_filter_categories")!!
            assertTrue(categories.callChangeListener(setOf("COURSES")))
            categories.values = setOf("COURSES")
            val unknown = fragment.findPreference<SwitchPreferenceCompat>("history_filter_unknown")!!
            assertTrue(unknown.callChangeListener(false))
            unknown.isChecked = false
            val searches = fragment.findPreference<SwitchPreferenceCompat>("history_filter_searches")!!
            assertTrue(searches.callChangeListener(false))
            searches.isChecked = false
            val importPreference = fragment.findPreference<Preference>("history_import_json")!!
            assertTrue(importPreference.onPreferenceClickListener!!.onPreferenceClick(importPreference))
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, shadowOf(activity).nextStartedActivityForResult.intent.action)
            val captured = Bundle().also(fragment::onSaveInstanceState)
            assertEquals(profile, captured.getString("profile"))
            val filter = HistoryTransferFilter.decode(captured.getString("selectedFilter")!!)
            assertEquals(setOf("COURSES"), filter.categories)
            assertFalse(filter.includeUnknownCategory)
            assertFalse(filter.searches)
            assertFalse(fragment.findPreference<Preference>("history_export_json")!!.isEnabled)

            val other = ProfileManager.createProfile(activity, "Other profile")!!
            assertEquals(other.id, ProfileManager.getActiveProfileId(activity))
            val saved = activity.supportFragmentManager.saveFragmentInstanceState(fragment)
            activity.supportFragmentManager.beginTransaction().remove(fragment).commitNow()
            fragment = HistoryPortabilitySettingsFragment().apply { setInitialSavedState(saved) }
            activity.supportFragmentManager.beginTransaction().add(android.R.id.content, fragment).commitNow()
            val restored = Bundle().also(fragment::onSaveInstanceState)
            assertEquals(profile, restored.getString("profile"))
            assertEquals(filter, HistoryTransferFilter.decode(restored.getString("selectedFilter")!!))
            assertEquals(setOf("COURSES"), fragment.findPreference<MultiSelectListPreference>("history_filter_categories")!!.values)
            assertFalse(fragment.findPreference<SwitchPreferenceCompat>("history_filter_unknown")!!.isChecked)
            assertFalse(fragment.findPreference<Preference>("history_import_json")!!.isEnabled)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
