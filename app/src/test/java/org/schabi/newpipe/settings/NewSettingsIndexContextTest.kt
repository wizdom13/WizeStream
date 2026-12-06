/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.preference.PreferenceManager
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.preferencesearch.SettingsSearchIndex
import org.schabi.newpipe.util.ReleaseVersionUtil

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class NewSettingsIndexContextTest {
    @Test
    fun settingsIndicatorsCanUseTheIndexWithoutAnInitializedAppSingleton() {
        val context = RuntimeEnvironment.getApplication()
        assertFalse(ReleaseVersionUtil.isReleaseApk(context))
        val index = SettingsSearchIndex.build(context)
        assertTrue(index.entries.any { it.searchIndexItemResId == R.xml.content_settings })
        assertFalse(index.entries.any { it.searchIndexItemResId == R.xml.update_settings })
        NewSettingsTracker(context).unseen()
    }

    @Test
    fun indicatorIndexIsReusedButRebuiltForLocaleAndTabletMode() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val tabletKey = context.getString(R.string.tablet_mode_key)
        val oldMode = prefs.getString(tabletKey, null)
        try {
            prefs.edit().putString(tabletKey, context.getString(R.string.tablet_mode_off_key)).commit()
            val phone = SettingsIndicatorIndex.entries(context)
            assertSame(phone, SettingsIndicatorIndex.entries(context))
            prefs.edit().putString(tabletKey, context.getString(R.string.tablet_mode_on_key)).commit()
            val tablet = SettingsIndicatorIndex.entries(context)
            assertNotSame(phone, tablet)
            assertTrue(tablet.any { it.key == context.getString(R.string.tablet_navigation_portrait_position_key) })
            val french = context.createConfigurationContext(
                Configuration(context.resources.configuration).apply { setLocale(Locale.FRENCH) }
            )
            assertNotSame(tablet, SettingsIndicatorIndex.entries(french))
            assertSame(SettingsIndicatorIndex.entries(french), SettingsIndicatorIndex.entries(french))
        } finally {
            prefs.edit().apply {
                if (oldMode == null) remove(tabletKey) else putString(tabletKey, oldMode)
            }.commit()
        }
    }

    @Test
    fun indicatorSnapshotReflectsAcknowledgementByAnotherTracker() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("new_settings_indicators", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val first = NewSettingsTracker(context)
            val second = NewSettingsTracker(context)
            val item = SettingsIndicatorIndex.entries(context).first()
            val id = context.resources.getResourceEntryName(item.searchIndexItemResId) + ":" + item.key
            prefs.edit().putStringSet("unseen", setOf(id)).commit()
            val before = first.unseen()
            assertEquals(listOf(item), before)
            assertSame(before, first.unseen())
            assertTrue(second.acknowledge(item))
            assertTrue(first.unseen().isEmpty())
        } finally {
            prefs.edit().clear().commit()
        }
    }
}
