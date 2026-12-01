/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import java.time.Duration
import java.util.Optional
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.PlayerBinding
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.player.Player

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PlayerChannelNavigationTest {
    @Test
    fun nameAndAvatarOpenTheDisplayedChannelWithoutPlaybackCommands() {
        val fixture = Fixture()
        clearInvocations(fixture.player)
        assertTrue(fixture.binding.channelTextView.performClick())
        assertTrue(fixture.binding.channelAvatarView.performClick())
        fixture.idle()
        assertEquals(listOf(fixture.expected, fixture.expected), fixture.opened)
        assertEquals(2, fixture.fullscreenExits)
        assertEquals(BottomSheetBehavior.STATE_COLLAPSED, fixture.sheet.state)
        verify(fixture.player, times(2)).currentStreamInfo
        verifyNoMoreInteractions(fixture.player)
        fixture.navigation.close()
    }

    @Test
    fun missingChannelAndDirectMetadataHaveNoClickableOrFocusableChannelAction() {
        val fixture = Fixture()
        fixture.navigation.update(fixture.info(channelUrl = " "))
        assertFalse(fixture.binding.channelTextView.isClickable)
        assertFalse(fixture.binding.channelAvatarView.isFocusable)
        assertFalse(fixture.binding.channelTextView.performClick())
        fixture.navigation.update(null)
        assertFalse(ViewCompat.performAccessibilityAction(fixture.binding.channelAvatarView, AccessibilityActionCompat.ACTION_CLICK.id, null))
        assertTrue(fixture.opened.isEmpty())
        assertEquals(0, fixture.fullscreenExits)
    }

    @Test
    fun pendingMetadataCannotNavigateUsingAStaleLabel() {
        val fixture = Fixture()
        val nextInfo = fixture.info(streamUrl = "https://www.youtube.com/watch?v=bbbbbbbbbbb")
        `when`(fixture.player.currentStreamInfo).thenReturn(Optional.of(nextInfo))
        fixture.binding.channelTextView.performClick()
        assertTrue(fixture.opened.isEmpty())
        assertEquals(0, fixture.fullscreenExits)
        fixture.navigation.close()
    }

    @Test
    fun savedActivityStatePreventsNavigationAndPlayerCollapse() {
        val fixture = Fixture()
        fixture.controller.pause().saveInstanceState(Bundle())
        assertTrue(fixture.activity.supportFragmentManager.isStateSaved)
        fixture.binding.channelAvatarView.performClick()
        assertTrue(fixture.opened.isEmpty())
        assertEquals(0, fixture.fullscreenExits)
        fixture.navigation.close()
    }

    @Test
    fun accessibilityActionOpensTheChannelAndCloseRemovesBothBindings() {
        val fixture = Fixture()
        assertTrue(ViewCompat.performAccessibilityAction(fixture.binding.channelTextView, AccessibilityActionCompat.ACTION_CLICK.id, null))
        assertEquals(listOf(fixture.expected), fixture.opened)
        fixture.navigation.close()
        assertFalse(fixture.binding.channelTextView.performClick())
        assertFalse(fixture.binding.channelAvatarView.performClick())
        assertFalse(fixture.binding.channelTextView.isFocusable)
        assertEquals(1, fixture.opened.size)
    }

    private class Fixture {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java).also { it.get().setTheme(R.style.LightTheme) }.setup()
        val activity = controller.get()
        val binding = PlayerBinding.inflate(LayoutInflater.from(activity))
        val player = mock(Player::class.java)
        val sheet = BottomSheetBehavior<FrameLayout>()
        val opened = mutableListOf<PlayerChannelNavigation.Target>()
        var fullscreenExits = 0
        val expected = PlayerChannelNavigation.Target(0, "https://www.youtube.com/watch?v=aaaaaaaaaaa", "https://www.youtube.com/channel/UCtest", "Test channel")
        val navigation: PlayerChannelNavigation

        init {
            val root = CoordinatorLayout(activity)
            val holder = FrameLayout(activity).apply {
                id = R.id.fragment_player_holder
                addView(binding.root)
            }
            root.addView(holder, CoordinatorLayout.LayoutParams(1080, 400).apply { behavior = sheet })
            activity.setContentView(root)
            root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1080, 1920)
            sheet.state = BottomSheetBehavior.STATE_EXPANDED
            idle()
            val currentInfo = info()
            `when`(player.currentStreamInfo).thenReturn(Optional.of(currentInfo))
            navigation = PlayerChannelNavigation(binding, player, { Optional.of(activity) }, { fullscreenExits++ }) { _, target -> opened += target }
        }

        fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))

        fun info(streamUrl: String = expected.streamUrl, channelUrl: String = expected.channelUrl): StreamInfo = mock(StreamInfo::class.java).also {
            `when`(it.serviceId).thenReturn(expected.serviceId)
            `when`(it.url).thenReturn(streamUrl)
            `when`(it.uploaderUrl).thenReturn(channelUrl)
            `when`(it.uploaderName).thenReturn(expected.channelName)
        }
    }
}
