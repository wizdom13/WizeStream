/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.graphics.Rect
import android.util.DisplayMetrics
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.databinding.PlayerBinding
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.ui.MainPlayerUi
import org.schabi.newpipe.player.ui.PlayerUiList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w600dp-h1000dp-port")
class FullscreenViewportLayoutTest {
    @Test
    fun staleNonzeroPortraitAncestorClipsTheSurfaceUntilTheMeasuredViewportIsApplied() {
        Fixture().use { fixture ->
            // The old path accepts the previous decor height because it is nonzero. Measure the
            // actual detail/appbar/thumbnail/player hierarchy, not a standalone SurfaceView.
            fixture.requestHeight(2000)
            fixture.layout(1200, 2000)
            fixture.assertVideoFits()
            fixture.layout(2000, 1200)
            assertEquals(2000, fixture.binding.detailThumbnailImageView.height)
            assertTrue("The tall ancestor clips the centered video at the window edge", fixture.surfaceBounds().bottom > 1200)

            fixture.bind()
            fixture.layout(2000, 1200)
            assertEquals(1200, fixture.binding.detailThumbnailImageView.height)
            assertEquals(1200, fixture.playerBinding.videoSurfaceContainer.height)
            fixture.assertVideoFits()
            verify(fixture.ui, never()).setFullscreen(false)
            verify(fixture.ui, never()).setFullscreen(true)
        }
    }

    @Test
    fun finalViewportResizeCorrectsAnEarlyHeightWithoutChangingFullscreenOrVideoSize() {
        Fixture().use { fixture ->
            fixture.bind()
            fixture.requestHeight(2000)
            fixture.layout(1200, 2000)

            repeat(3) {
                // Fullscreen and decoder dimensions remain unchanged throughout rotation.
                fixture.requestHeight(2000)
                fixture.layout(2000, 1200)
                assertEquals(1200, fixture.binding.detailThumbnailImageView.minimumHeight)
                fixture.assertVideoFits()
                fixture.layout(1200, 2000)
                assertEquals(2000, fixture.binding.detailThumbnailImageView.height)
                fixture.assertVideoFits()
            }
            verify(fixture.player, never()).pause()
            verify(fixture.player, never()).play()
            verify(fixture.player, never()).setRecovery()
        }
    }

    @Test
    @Config(qualifiers = "w1000dp-h600dp-land")
    fun wideTabletDetailsUseTheAvailableWindowAndInsetsInsteadOfDisplayHeight() {
        Fixture().use { fixture ->
            assertNotNull(fixture.binding.relatedItemsLayout)
            fixture.binding.detailMainContent.setPadding(0, 24, 0, 32)
            fixture.bind()
            fixture.requestHeight(2000)
            fixture.layout(1600, 900)
            assertEquals(844, fixture.binding.detailThumbnailImageView.height)
            fixture.assertVideoFits()

            // A smaller split-screen window is authoritative even if display metrics are larger.
            fixture.layout(1200, 650)
            assertEquals(594, fixture.binding.detailThumbnailImageView.height)
            fixture.assertVideoFits()
        }
    }

    @Test
    fun fullscreenSizingPreservesIntentionalZoomAndDoesNotTakeOverPipOrEmbeddedPlayback() {
        Fixture().use { fixture ->
            fixture.bind()
            fixture.requestHeight(2000)
            fixture.layout(1200, 2000)
            val surface = fixture.playerBinding.surfaceView
            surface.setResizeMode(RESIZE_MODE_ZOOM)
            surface.setUserTransform(1.5f, 40f, 20f)
            fixture.layout(2000, 1200)
            assertEquals(RESIZE_MODE_ZOOM, surface.getResizeMode())
            assertEquals(1.5f, surface.userZoomScale, 0f)

            field(fixture.fragment, "nativePipPrepared", true)
            fixture.layout(320, 180)
            assertEquals("The existing PiP owner keeps control until it applies its own height", 1200, fixture.binding.detailThumbnailImageView.layoutParams.height)
            fixture.requestHeight(1200)
            fixture.layout(320, 180)
            assertEquals(180, fixture.binding.detailThumbnailImageView.height)

            field(fixture.fragment, "nativePipPrepared", false)
            fixture.layout(2000, 1200)
            assertEquals(1200, fixture.binding.detailThumbnailImageView.height)
            fixture.fullscreen = false
            fixture.requestHeight(360)
            fixture.layout(1200, 2000)
            assertEquals(360, fixture.binding.detailThumbnailImageView.height)

            fixture.fullscreen = true
            fixture.videoSelected = false
            fixture.layout(1600, 900)
            assertEquals("A separately selected background/popup player must not resize Details", 360, fixture.binding.detailThumbnailImageView.height)
        }
    }

    @Test
    fun destroyingAndRecreatingTheDetailViewRetiresItsViewportListener() {
        Fixture().use { old ->
            old.bind()
            old.requestHeight(2000)
            old.layout(1200, 2000)
            old.layoutBeforeDraw(1200, 1800)
            old.owner.lifecycle.currentState = Lifecycle.State.DESTROYED

            Fixture(old.fragment).use { replacement ->
                replacement.bind()
                replacement.requestHeight(2000)
                replacement.layout(2000, 1200)
                replacement.assertVideoFits()
                old.binding.detailMainContent.viewTreeObserver.dispatchOnPreDraw()
                old.layout(1200, 1800)
                assertEquals(2000, old.binding.detailThumbnailImageView.layoutParams.height)
                assertEquals("An old view cannot resize the replacement's player", 1200, replacement.binding.detailThumbnailImageView.height)
            }
        }
    }

    @Test
    fun anAlreadyDestroyedViewCannotRegisterOrApplySizing() {
        Fixture().use { fixture ->
            fixture.requestHeight(2000)
            fixture.layout(1200, 2000)
            fixture.owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            fixture.bind()
            fixture.layout(2000, 1200)
            assertEquals(2000, fixture.binding.detailThumbnailImageView.layoutParams.height)
        }
    }

    private class ViewOwner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.CREATED }
    }

    private class Fixture(
        val fragment: VideoDetailFragment = mock(VideoDetailFragment::class.java, CALLS_REAL_METHODS)
    ) : AutoCloseable {
        private val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val owner = ViewOwner()
        val binding = FragmentVideoDetailBinding.inflate(LayoutInflater.from(context))
        val playerBinding = PlayerBinding.inflate(LayoutInflater.from(context), binding.playerPlaceholder, true)
        val player = mock(Player::class.java)
        val ui = mock(MainPlayerUi::class.java)
        var fullscreen = true
        var videoSelected = true
        private val host = FrameLayout(context).apply {
            addView(binding.root, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        init {
            binding.relatedItemsLayout?.visibility = View.GONE
            `when`(player.UIs()).thenReturn(PlayerUiList(ui))
            `when`(player.videoPlayerSelected()).thenAnswer { videoSelected }
            `when`(ui.binding).thenReturn(playerBinding)
            `when`(ui.isFullscreen).thenAnswer { fullscreen }
            doReturn(context).`when`(fragment).requireContext()
            doReturn(context.resources).`when`(fragment).resources
            doReturn(binding.root).`when`(fragment).view
            doReturn(owner).`when`(fragment).viewLifecycleOwner
            field(fragment, "binding", binding)
            field(fragment, "player", player)
            playerBinding.surfaceView.setAspectRatio(16f / 9f)
        }

        fun bind() = fragment.bindFullscreenViewport()

        fun requestHeight(height: Int) {
            VideoDetailFragment::class.java.getDeclaredMethod("setHeightThumbnail", Int::class.javaPrimitiveType, DisplayMetrics::class.java)
                .apply { isAccessible = true }
                .invoke(fragment, height, context.resources.displayMetrics)
        }

        fun layout(width: Int, height: Int) {
            // Drive Android's layout/pre-draw boundary and the requested follow-up traversal.
            repeat(4) {
                layoutBeforeDraw(width, height)
                val cancelledDraw = binding.detailMainContent.viewTreeObserver.dispatchOnPreDraw()
                if (!cancelledDraw && !host.isLayoutRequested) return
            }
            throw AssertionError("Fullscreen viewport sizing must converge without a layout loop")
        }

        fun layoutBeforeDraw(width: Int, height: Int) {
            host.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
            host.layout(0, 0, width, height)
        }

        fun surfaceBounds(): Rect = Rect(0, 0, playerBinding.surfaceView.width, playerBinding.surfaceView.height).also {
            (binding.detailMainContent as ViewGroup).offsetDescendantRectToMyCoords(playerBinding.surfaceView, it)
        }

        fun assertVideoFits() {
            val bounds = surfaceBounds()
            val viewport = binding.detailMainContent
            assertFalse("The decoded video must be laid out", bounds.isEmpty)
            assertTrue("Video top $bounds is outside the viewport", bounds.top >= viewport.paddingTop)
            assertTrue("Video bottom $bounds is outside ${viewport.height}", bounds.bottom <= viewport.height - viewport.paddingBottom)
            assertTrue("Video left is outside the viewport", bounds.left >= viewport.paddingLeft)
            assertTrue("Video right is outside the viewport", bounds.right <= viewport.width - viewport.paddingRight)
        }

        override fun close() {
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
        }
    }

    companion object {
        private fun field(target: VideoDetailFragment, name: String, value: Any) {
            VideoDetailFragment::class.java.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
        }
    }
}
