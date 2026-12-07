/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import android.app.Application
import android.content.Context
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class KioskBrowsePreferencesTest {
    private lateinit var context: Context
    private lateinit var original: String
    private var previousIncognito = false
    private val profiles = mutableListOf<String>()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        original = ProfileManager.getActiveProfileId(context)
        previousIncognito = IncognitoMode.isEnabled(context)
        IncognitoMode.setEnabled(context, false)
    }

    @After
    fun tearDown() {
        ProfileManager.setActiveProfile(context, original)
        profiles.forEach { ProfileManager.deleteProfile(context, it) }
        IncognitoMode.setEnabled(context, previousIncognito)
    }

    @Test
    fun choicesAreIsolatedByProfileServiceAndKioskAndClearedOnDeletion() {
        val first = createProfile()
        val initial = store(first, "plugin:fixture", "Home")
        val selection = mapOf("sort" to listOf("recent"), "category" to listOf("music"))
        assertTrue(initial.save(selection))
        assertEquals(selection, initial.read())
        assertNull(store(first, "plugin:other", "Home").read())
        assertNull(store(first, "plugin:fixture", "Latest").read())

        val second = createProfile()
        val other = store(second, "plugin:fixture", "Home")
        assertNull(initial.read())
        assertFalse(initial.save(mapOf("sort" to listOf("popular"))))
        assertTrue(other.save(mapOf("sort" to listOf("popular"))))
        assertTrue(ProfileManager.setActiveProfile(context, first))
        assertEquals(selection, initial.read())
        assertNull(other.read())

        val path = File(context.noBackupFilesDir, "kiosk-browse-preferences/$first")
        assertTrue(path.isDirectory)
        assertTrue(ProfileManager.setActiveProfile(context, second))
        assertTrue(ProfileManager.deleteProfile(context, first))
        assertFalse(path.exists())
        assertEquals(mapOf("sort" to listOf("popular")), other.read())
        assertFalse(initial.save(selection))
    }

    @Test
    fun incognitoDoesNotReadOrWriteChoicesAndInvalidValuesKeepTheLastRecord() {
        val profile = createProfile()
        val store = store(profile, "plugin:fixture", "Home")
        val original = mapOf("sort" to listOf("recent"))
        assertTrue(store.save(original))
        assertFalse(store.save(mapOf("sort" to listOf("a".repeat(129)))))
        assertFalse(store.save(mapOf("sort" to listOf("duplicate", "duplicate"))))
        assertEquals(original, store.read())

        IncognitoMode.setEnabled(context, true)
        assertNull(store.read())
        assertFalse(store.save(mapOf("sort" to listOf("popular"))))
        IncognitoMode.setEnabled(context, false)
        assertEquals(original, store.read())
        assertTrue(store.forget())
        assertNull(store.read())
    }

    private fun createProfile(): String = requireNotNull(ProfileManager.createProfile(context, "Kiosk fixture ${UUID.randomUUID().toString().take(8)}")).id.also(profiles::add)

    private fun store(profile: String, service: String, kiosk: String) = KioskBrowsePreferences(context, profile, service, kiosk)
}
