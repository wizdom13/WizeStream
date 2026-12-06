/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe

import android.app.Application
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MainNavigationChromeTest {
    @Test
    fun compactChromeRestoresOriginalGeometryAndSearchInsets() {
        Robolectric.buildActivity(AppCompatActivity::class.java).use { controller ->
            val activity = controller.get()
            activity.setTheme(R.style.DarkTheme)
            controller.setup()
            val binding = MainActivity.installMainContentView(activity)
            val toolbar = binding.toolbarLayout
            val originalHeight = toolbar.toolbar.layoutParams.height
            val originalRailWidth = binding.mainNavigationRail.layoutParams.width
            val originalTop = (binding.fragmentHolder.layoutParams as ViewGroup.MarginLayoutParams).topMargin
            toolbar.incognitoStatus.visibility = View.GONE
            val chrome = MainNavigationChrome(binding)

            repeat(2) {
                chrome.apply(true)
                val compactHeight = activity.resources.getDimensionPixelSize(R.dimen.main_compact_toolbar_height)
                val compactWidth = activity.resources.getDimensionPixelSize(R.dimen.main_compact_navigation_rail_width)
                assertEquals(compactHeight, toolbar.toolbar.layoutParams.height)
                assertEquals(compactHeight, toolbar.toolbarSearchContainer.root.layoutParams.height)
                assertEquals(compactWidth, chrome.railWidth)
                assertEquals(compactHeight, (binding.fragmentHolder.layoutParams as ViewGroup.MarginLayoutParams).topMargin)
                chrome.applySearchInsets(true)
                assertEquals(compactWidth, (binding.fragmentHolder.layoutParams as ViewGroup.MarginLayoutParams).marginStart)
                chrome.resetSearchInsets()
                val margins = binding.fragmentHolder.layoutParams as ViewGroup.MarginLayoutParams
                assertEquals(0, margins.marginStart)
                assertEquals(0, margins.bottomMargin)

                chrome.apply(false)
                assertEquals(originalHeight, toolbar.toolbar.layoutParams.height)
                assertEquals(originalRailWidth, binding.mainNavigationRail.layoutParams.width)
                assertEquals(originalTop, (binding.fragmentHolder.layoutParams as ViewGroup.MarginLayoutParams).topMargin)
            }
        }
    }
}
