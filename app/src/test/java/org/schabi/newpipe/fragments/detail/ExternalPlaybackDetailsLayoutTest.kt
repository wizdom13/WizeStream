/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.content.Intent
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import java.util.Optional
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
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
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.PlayerService
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.ui.PlayerUiList
import org.schabi.newpipe.player.ui.PopupPlayerUi

/** A newly opened Details view must initialize its own geometry with external playback active. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 33], application = Application::class, qualifiers = "w360dp-h800dp-port")
class ExternalPlaybackDetailsLayoutTest {
    @Test
    fun reconnectingBackgroundPlaybackSeparatesDetailsFromTheThumbnailWithoutRestarting() {
        assertExternalPlaybackLayout(popup = false)
    }

    @Test
    fun reconnectingPopupPlaybackSeparatesDetailsFromTheThumbnailWithoutRestarting() {
        assertExternalPlaybackLayout(popup = true)
    }

    @Test
    @Config(qualifiers = "w960dp-h600dp-land")
    fun wideDetailsKeepTheirOwnColumnWithoutAPhoneThumbnailMargin() {
        assertExternalPlaybackLayout(popup = false, wide = true)
    }

    @Test
    fun initialPhoneDetailsHaveSpacingEvenBeforeThePlayerConnects() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val binding = FragmentVideoDetailBinding.inflate(LayoutInflater.from(context))
        assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, binding.detailThumbnailImageView.layoutParams.height)
        val height = DetailThumbnailLayout.ensureInitialLayout(binding)
        assertTrue(height > 0)
        assertEquals(height, (binding.detailContentRootLayout.layoutParams as ViewGroup.MarginLayoutParams).topMargin)

        val fragment = mock(VideoDetailFragment::class.java, CALLS_REAL_METHODS)
        doReturn(context).`when`(fragment).requireContext()
        doReturn(context.resources).`when`(fragment).resources
        doReturn(binding.root).`when`(fragment).view
        doReturn(Optional.empty<View>()).`when`(fragment).getRoot()
        field(fragment, "binding", binding)
        fragment.onServiceConnected(mock(PlayerService::class.java))
        binding.root.measure(
            View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY)
        )
        binding.root.layout(0, 0, 360, 800)
        assertTrue(binding.detailThumbnailRootLayout.height > 0)
        assertTrue(binding.detailContentRootLayout.top >= binding.detailThumbnailRootLayout.bottom)
    }

    @Test
    @Config(qualifiers = "w960dp-h600dp-land")
    fun initialWideDetailsDoNotReserveAPhoneThumbnailMargin() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val binding = FragmentVideoDetailBinding.inflate(LayoutInflater.from(context))
        assertNotNull(binding.relatedItemsLayout)
        assertTrue(DetailThumbnailLayout.ensureInitialLayout(binding) > 0)
        assertEquals(0, (binding.detailContentRootLayout.layoutParams as ViewGroup.MarginLayoutParams).topMargin)
    }

    @Test
    fun initializationDoesNotOverwriteAnExplicitlySizedPlaybackThumbnail() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val binding = FragmentVideoDetailBinding.inflate(LayoutInflater.from(context))
        binding.detailThumbnailImageView.layoutParams = binding.detailThumbnailImageView.layoutParams.apply {
            height = 440
        }
        assertEquals(440, DetailThumbnailLayout.ensureInitialLayout(binding))
        assertEquals(440, binding.detailThumbnailImageView.layoutParams.height)
        assertEquals(440, (binding.detailContentRootLayout.layoutParams as ViewGroup.MarginLayoutParams).topMargin)
    }

    @Test
    fun externalPlayerCallbackWithoutADetailViewIsSafe() {
        val player = mock(Player::class.java)
        `when`(player.UIs()).thenReturn(PlayerUiList())
        val fragment = mock(VideoDetailFragment::class.java, CALLS_REAL_METHODS)
        fragment.onPlayerConnected(player, false)
        assertSame(player, fieldValue(fragment, "player"))
        verify(player, never()).handleIntent(any<Intent>() ?: Intent())
        verify(player, never()).setRecovery()
    }

    private fun assertExternalPlaybackLayout(popup: Boolean, wide: Boolean = false) {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        val queue = mock(PlayQueue::class.java)
        val player = mock(Player::class.java)
        val popupUi = mock(PopupPlayerUi::class.java)
        `when`(player.UIs()).thenReturn(if (popup) PlayerUiList(popupUi) else PlayerUiList())
        `when`(player.playQueue).thenReturn(queue)
        `when`(player.videoPlayerSelected()).thenReturn(false)
        `when`(player.popupPlayerSelected()).thenReturn(popup)
        `when`(player.audioPlayerSelected()).thenReturn(!popup)

        val fragment = mock(VideoDetailFragment::class.java, CALLS_REAL_METHODS)
        doReturn(context).`when`(fragment).requireContext()
        doReturn(context.resources).`when`(fragment).resources
        doReturn(Optional.empty<View>()).`when`(fragment).getRoot()
        field(fragment, "bottomSheetState", com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED)

        // A retained fragment gets another view while the background/popup queue survives.
        repeat(2) {
            val binding = FragmentVideoDetailBinding.inflate(LayoutInflater.from(context))
            doReturn(binding.root).`when`(fragment).view
            field(fragment, "binding", binding)

            assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, binding.detailThumbnailImageView.layoutParams.height)
            assertEquals(0, binding.detailThumbnailImageView.height)
            fragment.onPlayerConnected(player, false)
            val width = if (wide) 960 else 360
            val height = if (wide) 600 else 800
            binding.root.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
            binding.root.layout(0, 0, width, height)

            val thumbnail = binding.detailThumbnailRootLayout
            val content = binding.detailContentRootLayout
            assertTrue("The thumbnail must have a positive height", thumbnail.height > 0)
            if (wide) {
                assertNotNull(binding.relatedItemsLayout)
                assertEquals(0, (content.layoutParams as ViewGroup.MarginLayoutParams).topMargin)
            } else {
                assertTrue("Details must start below the thumbnail", content.top >= thumbnail.bottom)
                assertEquals(thumbnail.height, (content.layoutParams as ViewGroup.MarginLayoutParams).topMargin)
            }
            assertSame(player, fieldValue(fragment, "player"))
            assertSame(queue, player.playQueue)
        }
        verify(player, never()).handleIntent(any<Intent>() ?: Intent())
        verify(player, never()).setRecovery()
        verify(popupUi, never()).binding
        verify(popupUi, never()).removeViewFromParent()
    }

    private fun field(target: Any, name: String, value: Any) {
        VideoDetailFragment::class.java.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    }

    private fun fieldValue(target: Any, name: String): Any? = VideoDetailFragment::class.java.getDeclaredField(name).apply { isAccessible = true }.get(target)
}
