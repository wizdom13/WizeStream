/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Application
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WholeKeywordPreferenceTest {
    @Test
    fun feedChannelAndPreviewShareTheOptInRuleWithoutChangingSavedKeywords() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val keywordKey = context.getString(R.string.blocked_keywords_key)
        val wholeWordKey = context.getString(R.string.blocked_keywords_whole_words_key)
        val uploaderKey = context.getString(R.string.blocked_keywords_channel_names_key)
        prefs.edit().clear()
            .putString(keywordKey, "KI,spoiler")
            .putBoolean(context.getString(R.string.content_blocking_enabled_key), true)
            .commit()
        try {
            val partial = item("Ski lesson", "Ski channel")
            val exact = item("KI lesson", "Other channel")
            val uploader = item("Garden tour", "KI channel")
            for (target in listOf(ContentBlockingHelper.Target.SUBSCRIPTIONS, ContentBlockingHelper.Target.CHANNEL_PAGES)) {
                prefs.edit().remove(wholeWordKey).remove(uploaderKey).commit()
                assertTrue(ContentBlockingHelper.getRules(context, target).isBlocked(partial))
                prefs.edit().putBoolean(wholeWordKey, true).commit()
                val rules = ContentBlockingHelper.getRules(context, target)
                assertFalse(rules.isBlocked(partial))
                assertNull(rules.firstTitleKeyword(partial.name))
                assertTrue(rules.isBlocked(exact))
                assertEquals("ki", rules.firstTitleKeyword(exact.name))
                assertFalse(rules.isBlocked(uploader))
                assertNull(rules.firstUploaderKeyword(uploader.uploaderName))
                prefs.edit().putBoolean(uploaderKey, true).commit()
                val withUploader = ContentBlockingHelper.getRules(context, target)
                assertFalse(withUploader.isBlocked(partial))
                assertTrue(withUploader.isBlocked(uploader))
                assertEquals("ki", withUploader.firstUploaderKeyword(uploader.uploaderName))
                assertTrue(ContentBlockingHelper.shouldReloadForPreference(context, wholeWordKey, target))
                assertEquals("KI,spoiler", prefs.getString(keywordKey, null))
            }
        } finally {
            prefs.edit().clear().commit()
        }
    }

    private fun item(title: String, uploader: String) = StreamInfoItem(0, "https://example.org/video", title, StreamType.VIDEO_STREAM).apply {
        uploaderName = uploader
        uploaderUrl = "https://example.org/channel"
    }
}
