/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import android.app.Application
import android.graphics.Color
import android.view.ContextThemeWrapper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TagsHomeTabIconTest {
    @Test
    @Config(qualifiers = "notnight")
    fun lightContentIconUsesTheSameDarkTintAsHistory() {
        assertMatchingTint(R.style.LightTheme, Color.BLACK)
    }

    @Test
    @Config(qualifiers = "night")
    fun darkContentIconUsesTheSameLightTintAsHistory() {
        assertMatchingTint(R.style.DarkTheme, Color.WHITE)
    }

    private fun assertMatchingTint(theme: Int, expectedColor: Int) {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), theme)
        val tagIcon = TagsTab().getTabIconRes(context)
        val historyIcon = Tab.Type.HISTORY.tab.getDefaultTabIconRes(context)
        for (icon in listOf(tagIcon, historyIcon)) {
            context.resources.getXml(icon).use { parser ->
                while (parser.eventType != XmlPullParser.START_TAG && parser.eventType != XmlPullParser.END_DOCUMENT) {
                    parser.next()
                }
                assertEquals("vector", parser.name)
                val tint = parser.getAttributeResourceValue("http://schemas.android.com/apk/res/android", "tint", 0)
                assertEquals(R.color.defaultIconTint, tint)
                assertEquals(expectedColor, context.getColor(tint))
            }
        }
    }
}
