/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import android.app.Application
import android.content.Context
import android.view.View
import android.widget.PopupMenu
import androidx.preference.PreferenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SidebarVisibilityTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setup() {
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        KidsMode.lock()
    }

    @After
    fun cleanup() = KidsMode.lock()

    @Test
    fun presentationChoicesRemainSeparateAndCannotHideEssentialActions() {
        val first = ProfileManager.getActiveProfileId(context)
        val hiddenKiosk = requireNotNull(SidebarVisibility.kioskKey(0, "Trending"))
        assertNotEquals(hiddenKiosk, SidebarVisibility.kioskKey(1, "Trending"))
        val menu = PopupMenu(context, View(context)).menu
        menu.add(1, 21, 0, "History")
        menu.add(1, 22, 0, "Trending")
        menu.add(2, 23, 0, "Settings")
        menu.add(2, 24, 0, "Profiles")
        menu.add(2, 25, 0, "Customize")
        val keys = mapOf(21 to "HISTORY", 22 to hiddenKiosk)
        SidebarVisibility.apply(context, menu, keys)
        assertTrue(menu.findItem(21).isVisible)
        assertTrue(SidebarVisibility.save(context, first, mapOf("HISTORY" to false, hiddenKiosk to false)))
        SidebarVisibility.apply(context, menu, keys)
        assertFalse(menu.findItem(21).isVisible)
        assertFalse(menu.findItem(22).isVisible)
        assertTrue((23..25).all { menu.findItem(it).isVisible })

        val second = requireNotNull(ProfileManager.createProfile(context, "Second")).id
        assertFalse(SidebarVisibility.save(context, first, mapOf("HISTORY" to true)))
        SidebarVisibility.apply(context, menu, keys)
        assertTrue(menu.findItem(21).isVisible)
        assertTrue(menu.findItem(22).isVisible)
        assertTrue(SidebarVisibility.save(context, second, mapOf("ABOUT" to false)))
        assertTrue(ProfileManager.setActiveProfile(context, first))
        assertEquals(setOf("HISTORY", hiddenKiosk), SidebarVisibility.hidden(context, first))
        assertTrue(SidebarVisibility.save(context, first, mapOf("HISTORY" to true)))
        assertEquals(setOf(hiddenKiosk), SidebarVisibility.hidden(context, first))
        SidebarVisibility.clearProfile(context, second)
        assertTrue(SidebarVisibility.hidden(context, second).isEmpty())
    }

    @Test
    fun serviceSectionsShareAppearancePreferenceWithoutChangingIndividualKioskChoices() {
        val owner = ProfileManager.getActiveProfileId(context)
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val key = context.getString(R.string.show_service_sections_key)
        val kiosk = requireNotNull(SidebarVisibility.kioskKey(0, "Trending"))
        assertTrue(SidebarVisibility.serviceSectionsEnabled(context))
        assertTrue(SidebarVisibility.save(context, owner, mapOf(kiosk to false), false))
        assertFalse(prefs.getBoolean(key, true))
        assertFalse(SidebarVisibility.serviceSectionsEnabled(context))
        assertEquals(setOf(kiosk), SidebarVisibility.hidden(context, owner))
        prefs.edit().putBoolean(key, true).commit()
        assertTrue(SidebarVisibility.serviceSectionsEnabled(context))
        assertTrue(SidebarVisibility.save(context, owner, emptyMap(), false))
        assertEquals(setOf(kiosk), SidebarVisibility.hidden(context, owner))
        val other = requireNotNull(ProfileManager.createProfile(context, "Other")).id
        assertEquals(other, ProfileManager.getActiveProfileId(context))
        assertFalse(SidebarVisibility.save(context, owner, emptyMap(), true))
        assertFalse(SidebarVisibility.serviceSectionsEnabled(context))
        assertTrue(SidebarVisibility.hidden(context, other).isEmpty())
    }

    @Test
    fun lockedParentControlsAndUnavailableEntriesAreNotOverridden() {
        val owner = ProfileManager.getActiveProfileId(context)
        context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE).edit()
            .putStringSet("profiles", setOf(owner)).commit()
        assertFalse(SidebarVisibility.save(context, owner, mapOf("HISTORY" to false), false))
        assertTrue(SidebarVisibility.serviceSectionsEnabled(context))
        val menu = PopupMenu(context, View(context)).menu
        menu.add(1, 21, 0, "Settings").isVisible = false
        SidebarVisibility.apply(context, menu, emptyMap())
        assertFalse(menu.findItem(21).isVisible)
        assertEquals(setOf("other-kiosk"), SidebarVisibility.updateHidden(setOf("other-kiosk", "HISTORY"), mapOf("HISTORY" to true)))
    }
}
