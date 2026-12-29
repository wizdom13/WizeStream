/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.app.Application
import android.content.Context
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ExpandableSettingsGroupsTest {
    @Test
    fun pinsAreLinksToExistingSettingsAndCollapseIndependently() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("settings_navigation_groups", Context.MODE_PRIVATE)
        val owner = org.schabi.newpipe.profiles.ProfileManager.getActiveProfileId(context)
        val item = SettingsIndicatorIndex.entries(context).first { it.hasData() }
        val id = context.resources.getResourceEntryName(item.searchIndexItemResId) + ":" + item.key
        prefs.edit().clear().putStringSet("pins:$owner", setOf(id, "obsolete:missing")).putBoolean("expanded:pins:$owner", true).commit()
        val screen = PreferenceManager(context).createPreferenceScreen(context)
        val original = Preference(context).apply { key = item.key }
        screen.addPreference(original)
        val opened = mutableListOf<String>()
        PinnedSettings(screen) { opened.add(it.key) }
        assertEquals(4, screen.preferenceCount)
        val link = screen.getPreference(1)
        assertEquals(item.title, link.title)
        link.onPreferenceClickListener!!.onPreferenceClick(link)
        assertEquals(listOf(item.key), opened)
        val header = screen.getPreference(0)
        header.onPreferenceClickListener!!.onPreferenceClick(header)
        assertEquals(3, screen.preferenceCount)
        assertTrue(original.isVisible)
        assertFalse(screen.getPreference(1).isVisible)
        prefs.edit().clear().commit()
    }

    @Test
    fun expandsActualDestinationRowsIncludingUnclassifiedSettings() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("settings_navigation_groups", Context.MODE_PRIVATE).edit().clear().commit()
        val screen = PreferenceManager(context).createPreferenceScreen(context)
        fun row(key: String, destination: String) = Preference(context).apply {
            this.key = key
            fragment = destination
            screen.addPreference(this)
        }
        val content = ContentSettingsFragment::class.java.name
        val first = row("first", content)
        val second = row("second", content)
        val additional = row("additional", "example.AdditionalSettingsFragment")
        val groups = ExpandableSettingsGroups(screen)

        assertFalse(first.isVisible)
        assertFalse(second.isVisible)
        assertFalse(additional.isVisible)
        groups.expandFor(content)
        assertTrue(first.isVisible)
        assertTrue(second.isVisible)
        groups.expandFor(requireNotNull(additional.fragment))
        assertTrue(additional.isVisible)
        groups.setExpanded("content", false)
        assertFalse(first.isVisible)
        assertFalse(second.isVisible)
        assertTrue(additional.isVisible)
    }

    @Test
    fun preservesRowsAndPersistsExpansionAcrossRecreation() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("settings_navigation_groups", Context.MODE_PRIVATE).edit().clear().commit()
        fun screen() = PreferenceManager(context).createPreferenceScreen(context).apply {
            addPreference(
                Preference(context).apply {
                    key = "backup"
                    fragment = BackupRestoreSettingsFragment::class.java.name
                }
            )
            addPreference(
                Preference(context).apply {
                    key = "content"
                    fragment = ContentSettingsFragment::class.java.name
                }
            )
        }
        val first = screen()
        val groups = ExpandableSettingsGroups(first)
        assertTrue(first.findPreference<Preference>("backup")!!.isVisible)
        assertFalse(first.findPreference<Preference>("content")!!.isVisible)
        groups.expandFor(VimeoSettingsFragment::class.java.name)
        assertTrue(first.findPreference<Preference>("content")!!.isVisible)
        val second = screen()
        val restored = ExpandableSettingsGroups(second)
        assertTrue(second.findPreference<Preference>("content")!!.isVisible)
        restored.setExpanded("content", false)
        assertFalse(second.findPreference<Preference>("content")!!.isVisible)
        assertEquals(ContentSettingsFragment::class.java.name, second.findPreference<Preference>("content")!!.fragment)
        assertTrue(second.findPreference<Preference>("backup")!!.isVisible)
    }
}
