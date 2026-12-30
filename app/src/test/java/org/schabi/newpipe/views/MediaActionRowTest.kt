// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.views

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.TextView
import androidx.core.view.children
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.databinding.PlaylistControlBinding

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w320dp-h640dp-port-mdpi")
class MediaActionRowTest {
    private val inflater get() = LayoutInflater.from(ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme))

    private fun measure(view: View) {
        view.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        view.layout(0, 0, 320, view.measuredHeight)
    }

    @Test
    fun playlistButtonsShareSpaceAndKeepTheirLabelsAndTargets() {
        val binding = PlaylistControlBinding.inflate(inflater)
        val controls = listOf(binding.playlistCtrlPlayAllButton, binding.playlistCtrlPlayPopupButton, binding.playlistCtrlPlayBgButton)
        val label = controls.first().getChildAt(0) as TextView
        label.text = "A longer translated playlist action"
        measure(binding.root)
        controls.forEach {
            assertTrue(it.width >= 105 && it.height >= 48)
            assertTrue(it.isClickable && it.isFocusable)
            assertEquals(20, (it.getChildAt(0) as TextView).compoundDrawablesRelative[0].bounds.width())
        }
        assertTrue(label.height <= controls.first().height)
    }

    @Test
    fun phoneActions() = checkVideoActions()

    @Test
    @Config(qualifiers = "w960dp-h600dp-land-mdpi")
    fun landscapeActions() = checkVideoActions()

    private fun checkVideoActions() {
        val binding = FragmentVideoDetailBinding.inflate(inflater)
        measure(binding.detailControlPanel)
        binding.detailControlPanel.children.filterIsInstance<TextView>().forEach {
            assertTrue(it.width >= 48 && it.height >= 48)
            assertEquals(20, it.compoundDrawablesRelative[1].bounds.height())
            assertTrue(it.isClickable && it.isFocusable)
        }
        val extra = binding.detailSecondaryControlPanel
        extra.visibility = View.VISIBLE
        extra.children.forEach { it.visibility = View.VISIBLE }
        val scroll = extra.parent as HorizontalScrollView
        measure(scroll)
        assertTrue(extra.width > scroll.width)
        extra.children.filter { it.visibility == View.VISIBLE }.forEach { assertTrue(it.width >= 48 && it.height >= 48) }
    }
}
