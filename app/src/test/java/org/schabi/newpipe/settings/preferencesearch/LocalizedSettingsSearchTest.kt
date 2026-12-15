/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.preferencesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalizedSettingsSearchTest {
    @Test
    fun localizedFormattingDoesNotHideASettingOrRewriteItsTitle() {
        val item = PreferenceSearchItem("caption", "التـَرْجَمَة", "حجم\u00a0النص", "７２０p", "Video", 1)
        val searcher = PreferenceSearcher(PreferenceSearchConfiguration())
        searcher.add(listOf(item))
        for (query in listOf("الترجمة", "\u2067الترجمة\u2069", "حجم النص", "720p", "Video\u202f720p")) {
            assertEquals(listOf(item), searcher.searchFor(query))
        }
        assertEquals("التـَرْجَمَة", item.title)
        assertTrue(searcher.searchFor("\u200f\u00a0ـ").isEmpty())
    }
}
