/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Activity
import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.RouterActivity
import org.schabi.newpipe.extractor.ServiceList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class VimeoSearchLinkTest {
    @Test
    fun publicAndSharedUnlistedLinksKeepTheirFullIdentity() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            val publicUrl = "https://vimeo.com/76979871"
            val unlisted = "https://player.vimeo.com/video/76979871?h=abcd1234ef#t=30s"
            for ((text, url) in listOf("  $publicUrl " to publicUrl, "Watch this $unlisted on Vimeo" to unlisted)) {
                assertTrue(OpenServiceLinkDialog.openVimeoLinkIfPresent(activity, ServiceList.Vimeo.serviceId, text))
                val intent = shadowOf(activity).nextStartedActivity
                assertEquals(RouterActivity::class.java.name, intent.component?.className)
                assertEquals(url, intent.dataString)
            }
        }
    }

    @Test
    fun keywordsOtherServicesAndUnsupportedUrlsStayOnTheirExistingPaths() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            for (query in listOf("", "tiny animation", "https://example.org/123", "https://vimeo.com/76979871?h=bad")) {
                assertFalse(OpenServiceLinkDialog.openVimeoLinkIfPresent(activity, ServiceList.Vimeo.serviceId, query))
            }
            assertFalse(OpenServiceLinkDialog.openVimeoLinkIfPresent(activity, ServiceList.YouTube.serviceId, "https://vimeo.com/76979871"))
            assertNull(shadowOf(activity).nextStartedActivity)
        }
    }
}
