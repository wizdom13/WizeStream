/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.navigation.NavigationView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R

class TagsDrawerTest {
    @Test
    fun tagsEndsTheKioskGroupAndOpensTheActiveService() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val sections = context.getString(R.string.show_service_sections_key)
        val prompt = "github_star_prompt_completed"
        val previous = prefs.all
        val changelog = context.getSharedPreferences("changelog", Context.MODE_PRIVATE)
        val seen = changelog.all["last_seen_release"] as? Int
        try {
            prefs.edit().putBoolean(sections, true).putBoolean(prompt, true).commit()
            changelog.edit().putInt("last_seen_release", Int.MAX_VALUE).commit()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val menu = activity.findViewById<NavigationView>(R.id.drawer_layout).menu
                    val items = (0 until menu.size()).map { menu.getItem(it) }.filter { it.isVisible }
                    val index = items.indices.single { items[it].title == activity.getString(R.string.tags_home_title) }
                    val tags = items[index]
                    assertEquals(R.id.menu_kiosks_group, tags.groupId)
                    assertEquals(R.id.menu_kiosks_group, items[index - 1].groupId)
                    assertEquals(R.id.menu_options_about_group, items[index + 1].groupId)
                    assertTrue(menu.performIdentifierAction(tags.itemId, 0))
                    activity.supportFragmentManager.executePendingTransactions()
                    assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_holder) is TagsHomeFragment)
                }
            }
        } finally {
            prefs.edit().apply {
                for (key in listOf(sections, prompt)) {
                    if (key in previous) putBoolean(key, previous[key] as Boolean) else remove(key)
                }
            }.commit()
            changelog.edit().apply {
                if (seen == null) remove("last_seen_release") else putInt("last_seen_release", seen)
            }.commit()
        }
    }
}
