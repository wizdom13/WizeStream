/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.external_communication

import android.content.ComponentName
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

class ShareShortcutTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val profile = ProfileManager.getActiveProfileId(context)
    private val store = ShareShortcut.preferences(context)
    private val original = store.getString(profile, null)
    private val privateMode = IncognitoMode.isEnabled(context)
    private val component = ComponentName("example.invalid", "example.invalid.Send")

    @Before
    fun reset() {
        IncognitoMode.setEnabled(context, false)
        ShareShortcut.forgetProfile(context, profile)
    }

    @After
    fun restore() {
        ShareShortcut.forgetProfile(context, profile)
        store.edit().putString(profile, original).apply()
        IncognitoMode.setEnabled(context, privateMode)
    }

    private fun observes(text: String): Boolean {
        val chooser = Intent(Intent.ACTION_CHOOSER)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        ShareShortcut.observeChoice(context, chooser, send)
        return chooser.hasExtra(Intent.EXTRA_CHOSEN_COMPONENT_INTENT_SENDER)
    }

    @Test
    fun onlyOptedInPublicLinksRequestAChooserCallback() {
        val url = "https://example.invalid/watch?t=42"
        assertFalse(observes(url))
        store.edit().putString(profile, "").apply()
        assertFalse(observes("plain notes"))
        listOf("content://media/video/1", "file:///private", "https://", "https://user:pass@example.org").forEach {
            assertFalse(ShareShortcut.isWebLink(it))
            assertFalse(observes(it))
        }
        assertTrue(observes(url))
        assertEquals("", store.getString(profile, null))
        IncognitoMode.setEnabled(context, true)
        assertFalse(observes(url))
    }

    @Test
    fun privateModeHidesTheComponentAndDisablingErasesIt() {
        store.edit().putString(profile, component.flattenToString()).apply()
        assertEquals(component, ShareShortcut.current(context))
        assertNull(ShareShortcut.resolve(context, component))
        IncognitoMode.setEnabled(context, true)
        assertNull(ShareShortcut.current(context))
        IncognitoMode.setEnabled(context, false)
        assertEquals(component, ShareShortcut.current(context))
        ShareShortcut.forgetProfile(context, profile)
        assertFalse(store.contains(profile))
    }

    @Test
    fun anotherProfilesChoiceIsNeverUsedOrCleared() {
        val other = java.util.UUID.randomUUID().toString()
        try {
            store.edit().putString(other, component.flattenToString()).apply()
            assertNull(ShareShortcut.current(context))
            ShareShortcut.forgetProfile(context, profile)
            assertEquals(component.flattenToString(), store.getString(other, null))
        } finally {
            ShareShortcut.forgetProfile(context, other)
        }
    }
}
