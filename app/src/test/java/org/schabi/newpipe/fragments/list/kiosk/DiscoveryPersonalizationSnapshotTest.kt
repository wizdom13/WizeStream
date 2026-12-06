/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import android.app.Application
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DiscoveryPersonalizationSnapshotTest {
    private fun item(service: Int, title: String, url: String): StreamInfoItem = StreamInfoItem(
        service,
        url,
        title,
        StreamType.VIDEO_STREAM
    )

    @Test
    fun changedPreferencesInvalidatePreviouslyLoadedKiosksAndMatchEquivalentUnicode() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val initial = DiscoveryPersonalization.load(context) { error("Unexpected history read") }
        val items = listOf(item(0, "News", "news"), item(1, "Café science", "science"))
        prefs.edit().putString("discovery_interests", "ＣＡＦＥ\u0301   SCIENCE").apply()
        assertFalse(initial.isCurrent(context))
        val updated = DiscoveryPersonalization.load(context) { error("Unexpected history read") }
        assertTrue(updated.isCurrent(context))
        assertEquals(listOf("Café science", "News"), updated.apply(items).map { it.name })
        prefs.edit().remove("discovery_interests").apply()
        assertFalse(updated.isCurrent(context))
    }

    @Test
    fun watchedFilteringUsesOnlyTheActiveProfileAndKeepsServiceIdentity() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit().putBoolean("discovery_watched", true).apply()
        val firstProfile = ProfileManager.getActiveProfileId(context)
        val readProfiles = mutableListOf<String>()
        val first = DiscoveryPersonalization.load(context) {
            readProfiles += it
            listOf("0:shared")
        }
        val items = listOf(item(0, "First", "shared"), item(1, "Other service", "shared"))
        assertEquals(listOf("Other service"), first.apply(items).map { it.name })
        val secondProfile = requireNotNull(ProfileManager.createProfile(context, "Other listener")).id
        assertFalse(first.isCurrent(context))
        val second = DiscoveryPersonalization.load(context) {
            readProfiles += it
            emptyList()
        }
        assertTrue(second.isCurrent(context))
        assertEquals(items, second.apply(items))
        assertEquals(listOf(firstProfile, secondProfile), readProfiles)
    }
}
