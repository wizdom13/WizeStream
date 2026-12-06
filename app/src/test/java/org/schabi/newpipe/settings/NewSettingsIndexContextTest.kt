/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.app.Application
import org.junit.Assert.assertFalse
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
}
