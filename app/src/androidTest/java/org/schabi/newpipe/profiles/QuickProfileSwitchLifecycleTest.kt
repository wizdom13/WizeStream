/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.profiles

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.appcompat.widget.PopupMenu
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.fragments.MainFragment
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.settings.tabs.Tab
import org.schabi.newpipe.settings.tabs.TabsManager
import org.schabi.newpipe.util.KEY_MAIN_PAGE_CHANGE
import org.schabi.newpipe.util.KEY_THEME_CHANGE

@RunWith(AndroidJUnit4::class)
class QuickProfileSwitchLifecycleTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)

    @Test
    fun quickToolbarSwitchesProfilesRepeatedlyWithFreshHomeFragments() {
        val original = ProfileManager.getActiveProfile(context)
        val keys = listOf(
            context.getString(R.string.saved_tabs_key),
            context.getString(R.string.quick_profile_toolbar_key),
            "github_star_prompt_completed",
            KEY_MAIN_PAGE_CHANGE,
            KEY_THEME_CHANGE
        )
        val previous = keys.associateWith { preferences.all[it] }
        var target: ProfileRecord? = null
        try {
            target = requireNotNull(
                ProfileManager.createProfile(context, "Switch ${UUID.randomUUID().toString().take(8)}")
            )
            val destination = requireNotNull(target)
            // A plugin-required process rebirth cannot run inside this instrumentation process.
            assumeFalse(PluginManager.requiresProfileRestart(context))
            assertTrue(ProfileManager.setActiveProfile(context, original.id))
            preferences.edit()
                .putBoolean(context.getString(R.string.quick_profile_toolbar_key), true)
                .putBoolean("github_star_prompt_completed", true)
                .putBoolean(KEY_MAIN_PAGE_CHANGE, false)
                .putBoolean(KEY_THEME_CHANGE, false)
                .commit()
            TabsManager.getManager(context).saveTabs(listOf(Tab.Type.BLANK.tab, Tab.Type.BOOKMARKS.tab))
            if (Build.VERSION.SDK_INT >= 33) {
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
            }
            val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                repeat(2) {
                    switchTo(scenario, destination)
                    switchTo(scenario, original)
                }
            }
        } finally {
            ProfileManager.setActiveProfile(context, original.id)
            target?.let { ProfileManager.deleteProfile(context, it.id) }
            preferences.edit().apply {
                previous.forEach { (key, value) ->
                    when (value) {
                        is Boolean -> putBoolean(key, value)
                        is String -> putString(key, value)
                        else -> remove(key)
                    }
                }
            }.commit()
        }
    }

    private fun switchTo(scenario: ActivityScenario<MainActivity>, target: ProfileRecord) {
        lateinit var oldActivity: MainActivity
        lateinit var oldHome: MainFragment
        scenario.onActivity { activity ->
            oldActivity = activity
            activity.supportFragmentManager.executePendingTransactions()
            oldHome = activity.supportFragmentManager.findFragmentById(R.id.fragment_holder) as MainFragment
            val menu = PopupMenu(activity, activity.findViewById(android.R.id.content)).menu
            QuickProfileToolbar.prepareMenu(activity, menu, true, false)
            assertTrue(activity.onOptionsItemSelected(requireNotNull(menu.findItem(R.id.action_quick_profile_selector))))
        }
        onView(withText(ProfileManager.getDisplayName(context, target))).inRoot(isDialog()).perform(click())
        val deadline = SystemClock.uptimeMillis() + 10_000
        var restored = false
        while (!restored && SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                if (activity !== oldActivity && !activity.isDestroyed && !activity.supportFragmentManager.isDestroyed) {
                    activity.supportFragmentManager.executePendingTransactions()
                    val home = activity.supportFragmentManager.findFragmentById(R.id.fragment_holder)
                    if (home is MainFragment && home.isAdded && home.view != null) {
                        assertEquals(target.id, ProfileManager.getActiveProfileId(context))
                        assertNotSame(oldHome, home)
                        assertTrue(oldActivity.intent.filterEquals(activity.intent))
                        restored = true
                    }
                }
            }
            if (!restored) SystemClock.sleep(50)
        }
        assertTrue("New profile activity did not become ready", restored)
    }
}
