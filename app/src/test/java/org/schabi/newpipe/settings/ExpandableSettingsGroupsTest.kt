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
