/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.playlist

import android.app.Application
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PlaylistSelectionChromeTest {
    @Test
    fun hidesOnlyVisibleNormalControlsAndRestoresOnEveryExit() {
        val context = RuntimeEnvironment.getApplication()
        val toolbar = View(context)
        val editControls = View(context)
        val alreadyHidden = View(context).apply { visibility = View.GONE }
        val invisible = View(context).apply { visibility = View.INVISIBLE }
        val chrome = PlaylistSelectionChrome()
        repeat(2) {
            chrome.hide(toolbar, editControls, alreadyHidden, invisible, null)
            chrome.hide(toolbar)
            assertEquals(View.GONE, toolbar.visibility)
            assertEquals(View.GONE, editControls.visibility)
            chrome.restore()
            chrome.restore()
            assertEquals(View.VISIBLE, toolbar.visibility)
            assertEquals(View.VISIBLE, editControls.visibility)
            assertEquals(View.GONE, alreadyHidden.visibility)
            assertEquals(View.INVISIBLE, invisible.visibility)
        }
    }
}
