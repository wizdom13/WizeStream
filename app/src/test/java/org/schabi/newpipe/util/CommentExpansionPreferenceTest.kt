/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Application
import androidx.preference.PreferenceManager
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.util.text.TextEllipsizer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CommentExpansionPreferenceTest {
    @Test
    fun defaultIsCollapsedAndOnlyYouTubeUsesOptInForEveryBinding() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val key = context.getString(R.string.comment_auto_expand_key)
        val text = Description("A long comment", Description.PLAIN_TEXT)
        fun bind(service: Int, expanded: Boolean) {
            val ellipsizer = mock(TextEllipsizer::class.java)
            CommentExpansionPreference.show(context, service, ellipsizer, text)
            verify(ellipsizer).setContent(text)
            if (expanded) verify(ellipsizer).expand() else verify(ellipsizer).ellipsize()
            verifyNoMoreInteractions(ellipsizer)
        }
        prefs.edit().remove(key).apply()
        bind(ServiceList.YouTube.serviceId, false)
        prefs.edit().putBoolean(key, true).apply()
        bind(ServiceList.YouTube.serviceId, true)
        bind(ServiceList.SoundCloud.serviceId, false)
        prefs.edit().putBoolean(key, false).apply()
        bind(ServiceList.YouTube.serviceId, false)
    }
}
