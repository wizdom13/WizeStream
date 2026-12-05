/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.app.Application
import android.os.Looper
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.Info
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.util.InfoCache

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ContentCountryPreferencesTest {
    @Test
    fun committedCountryUpdatesExtractorAndRejectsRetiredCacheWrites() {
        val context = RuntimeEnvironment.getApplication()
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val key = context.getString(R.string.content_country_key)
        val originalPreference = preferences.getString(key, null)
        val originalCountry = NewPipe.getPreferredContentCountry()
        val cache = InfoCache.getInstance()
        val url = "https://example.com/kiosk"
        val first = object : Info(0, "old", url, url, "Old") {}
        val second = object : Info(0, "new", url, url, "New") {}
        val type = InfoCache.Type.KIOSK
        preferences.edit().putString(key, "US").commit()
        val listener = ContentCountryPreferences.observe(context)
        try {
            cache.clearCache()
            assertEquals(ContentCountry("US"), NewPipe.getPreferredContentCountry())
            val previousGeneration = cache.generation
            cache.putInfoIfGeneration(previousGeneration, 0, url, first, type)
            assertSame(first, cache.getFromKey(0, url, type))

            preferences.edit().putString(key, "CA").commit()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(ContentCountry("CA"), NewPipe.getPreferredContentCountry())
            assertNull(cache.getFromKey(0, url, type))
            cache.putInfoIfGeneration(previousGeneration, 0, url, first, type)
            assertNull(cache.getFromKey(0, url, type))

            val currentGeneration = cache.generation
            cache.putInfoIfGeneration(currentGeneration, 0, url, second, type)
            ContentCountryPreferences.applyCurrent(context)
            assertEquals(currentGeneration, cache.generation)
            assertSame(second, cache.getFromKey(0, url, type))
        } finally {
            preferences.unregisterOnSharedPreferenceChangeListener(listener)
            preferences.edit().apply {
                if (originalPreference == null) remove(key) else putString(key, originalPreference)
            }.commit()
            cache.updateContentCountry(originalCountry)
            cache.clearCache()
        }
    }
}
