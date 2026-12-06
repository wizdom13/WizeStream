/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.views

import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding

/** Exercises the real inflated detail layout on API 29, not the Motorola compositor bug. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29, maxSdkVersion = 29)
class DetailPanelRenderingDeviceTest {
    @Test
    fun softwareLayerRemainsScopedToDetailsDuringSurfaceReplacement() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val binding = FragmentVideoDetailBinding.inflate(activity.layoutInflater)
                activity.setContentView(binding.root)
                val panel = binding.detailContentRootLayout
                val title = binding.detailVideoTitleView
                title.text = "Android 10 detail title"
                title.alpha = 0.75f
                val playerLayer = binding.playerPlaceholder.layerType
                val pagerLayer = binding.viewPager.layerType
                val rootLayer = binding.root.layerType
                val titleLayer = title.layerType

                for (surface in listOf(SurfaceView(activity), TextureView(activity))) {
                    val originalSurfaceLayer = surface.layerType
                    binding.playerPlaceholder.addView(surface, FrameLayout.LayoutParams(200, 100))
                    repeat(3) {
                        DetailTextRendering.apply(binding.root)
                        DetailTextRendering.apply(panel)
                    }
                    assertEquals(View.LAYER_TYPE_SOFTWARE, panel.layerType)
                    assertEquals(rootLayer, binding.root.layerType)
                    assertEquals(playerLayer, binding.playerPlaceholder.layerType)
                    assertEquals(pagerLayer, binding.viewPager.layerType)
                    assertEquals(originalSurfaceLayer, surface.layerType)
                    assertEquals(titleLayer, title.layerType)
                    assertEquals("Android 10 detail title", title.text.toString())
                    assertEquals(0.75f, title.alpha, 0f)
                    binding.playerPlaceholder.removeView(surface)
                }
            }
        }
    }
}
