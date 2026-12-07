/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.test.core.app.ActivityScenario
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.R
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.databinding.PlayerBinding

class AdaptivePrimaryActionsLayoutTest {
    @Test
    fun closeAndMoreRemainInBoundsWithEveryPrimaryActionVisible() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val config = Configuration(activity.resources.configuration).apply { fontScale = 1.6f }
                val context = ContextThemeWrapper(activity.createConfigurationContext(config), R.style.DarkTheme)
                val binding = PlayerBinding.inflate(LayoutInflater.from(context))
                val row = binding.primaryControls
                binding.playerCloseButton.visibility = View.VISIBLE
                binding.moreOptionsButton.visibility = View.VISIBLE
                binding.audioTrackTextView.visibility = View.VISIBLE
                binding.audioTrackTextView.text = "Long audio language label"
                binding.qualityTextView.text = "1080p"
                binding.playbackSpeed.text = "1.25x"
                binding.queueButton.visibility = View.VISIBLE
                binding.commentsButton.visibility = View.VISIBLE
                binding.learningNoteButton.visibility = View.VISIBLE
                binding.segmentsButton.visibility = View.VISIBLE
                val density = context.resources.displayMetrics.density
                for (widthDp in listOf(240, 320, 960)) {
                    for (rtl in listOf(false, true)) {
                        row.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                        for (showTitle in listOf(false, true)) {
                            binding.metadataView.visibility = if (showTitle) View.VISIBLE else View.GONE
                            val width = (widthDp * density).roundToInt()
                            row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                            row.layout(0, 0, width, row.measuredHeight)
                            for (fixed in listOf(binding.playerCloseButton, binding.moreOptionsButton)) {
                                assertTrue(fixed.left >= 0 && fixed.right <= width)
                                assertTrue(fixed.measuredWidth >= (48 * density).roundToInt())
                            }
                            val scroll = binding.primaryActionsScroll
                            assertTrue(scroll.measuredWidth > 0)
                            if (widthDp == 240) {
                                assertTrue(scroll.canScrollHorizontally(1) || scroll.canScrollHorizontally(-1))
                            }
                        }
                    }
                }
            }
        }
    }
}
