/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentDescriptionBinding

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DescriptionSelectionLayoutTest {
    @Test
    fun headerKeepsATouchTargetEvenWithMissingOrLongDates() {
        val app = RuntimeEnvironment.getApplication()
        val config = Configuration(app.resources.configuration).apply { fontScale = 1.6f }
        val context = ContextThemeWrapper(app.createConfigurationContext(config), R.style.DarkTheme)
        val density = context.resources.displayMetrics.density
        for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) {
            for (showDate in listOf(false, true)) {
                val binding = FragmentDescriptionBinding.inflate(LayoutInflater.from(context))
                binding.root.layoutDirection = direction
                binding.detailUploadDateView.text = "Wednesday, December 23, 2026"
                binding.detailUploadDateView.visibility = if (showDate) View.VISIBLE else View.GONE
                binding.detailDescriptionView.text = "Description"
                val width = (280 * density).toInt()
                binding.root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), 0)
                binding.root.layout(0, 0, width, binding.root.measuredHeight)
                val button = binding.detailSelectDescriptionButton
                assertEquals((48 * density).toInt(), button.width)
                assertEquals(button.width, button.height)
                assertTrue(button.left >= 0 && button.right <= width)
                assertTrue(binding.detailDescriptionView.top >= button.bottom)
                if (showDate) assertTrue(binding.detailDescriptionView.top >= binding.detailUploadDateView.bottom)
            }
        }
    }
}
