// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.views

import android.app.Application
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class JumpToTopHostTest {
    @Test
    fun skipsSingleChildContainers() {
        val app = RuntimeEnvironment.getApplication()
        val host = FrameLayout(app)
        val restricted = ScrollView(app)
        val list = View(app)
        host.addView(restricted)
        restricted.addView(list)
        assertSame(host, JumpToTop.hostFor(list))
    }
}
