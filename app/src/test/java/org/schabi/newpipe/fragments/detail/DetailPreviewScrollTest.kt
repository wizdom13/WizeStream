/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import com.google.android.material.appbar.CollapsingToolbarLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h800dp-port")
class DetailPreviewScrollTest {
    @Test
    fun unplayedPhonePreviewHasNoParallaxAndPlaybackCanRestoreItsOwnOffset() = verifyPreview()

    @Test
    @Config(qualifiers = "w960dp-h600dp-land")
    fun unplayedWidePreviewHasNoParallaxAndPlaybackCanRestoreItsOwnOffset() = verifyPreview()

    private fun verifyPreview() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val binding = FragmentVideoDetailBinding.inflate(LayoutInflater.from(context))
        val params = binding.detailThumbnailRootLayout.layoutParams as CollapsingToolbarLayout.LayoutParams

        assertEquals(CollapsingToolbarLayout.LayoutParams.COLLAPSE_MODE_PARALLAX, params.collapseMode)
        assertEquals(0f, params.parallaxMultiplier, 0f)
        assertFalse(DetailThumbnailLayout.updateCollapseParallax(binding, false))
        assertTrue(DetailThumbnailLayout.updateCollapseParallax(binding, true))
        assertEquals(0.5f, params.parallaxMultiplier, 0f)
        assertFalse(DetailThumbnailLayout.updateCollapseParallax(binding, true))
        assertTrue(DetailThumbnailLayout.updateCollapseParallax(binding, false))
        assertEquals(0f, params.parallaxMultiplier, 0f)
    }
}
