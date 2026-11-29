/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Menu
import android.view.View
import android.widget.Button
import androidx.appcompat.widget.PopupMenu
import androidx.preference.PreferenceManager
import java.util.Optional
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.voiceover.VoiceOverController
import org.schabi.newpipe.player.voiceover.VoiceOverPhase
import org.schabi.newpipe.player.voiceover.VoiceOverRequest
import org.schabi.newpipe.player.voiceover.VoiceOverState
import org.schabi.newpipe.player.voiceover.VoiceOverTarget
import org.schabi.newpipe.player.voiceover.VoiceOverVideo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class VoiceOverMenuTest {
    @Test
    fun unavailablePlayerDoesNotNeedAControllerOrAddVoiceActions() {
        VoiceOverUiFixture().use { fixture ->
            val player = mock(Player::class.java)
            assertFalse(VoiceOverMenu.available(player))
            val menu = fixture.menu()
            VoiceOverMenu.add(menu, fixture.anchor, player)
            assertEquals(0, menu.size())
            verify(player, never()).voiceOver
        }
    }

    @Test
    fun eligibleVideoHasVoiceActionWithZeroOrOneNativeTrackWithoutStartingWork() {
        VoiceOverUiFixture().use { fixture ->
            val track = AudioStream.Builder().setId("original")
                .setContent("https://example.invalid/audio", true)
                .setMediaFormat(MediaFormat.M4A).setAudioTrackName("Original").build()
            listOf(emptyList(), listOf(track)).forEach { streams ->
                fixture.eligibleTarget = fixture.target
                val menu = fixture.menu()
                PlaybackLanguageMenu.audio(fixture.context, menu, NATIVE_GROUP, streams, true, {})
                assertTrue(VoiceOverMenu.available(fixture.player))
                VoiceOverMenu.add(menu, fixture.anchor, fixture.player)
                assertEquals(streams.size + 1, menu.size())
                assertEquals(R.id.voice_over_menu_group, menu.findItem(R.id.voice_over_translation).groupId)
                assertNull(menu.findItem(R.id.voice_over_stop))
                if (streams.isNotEmpty()) assertEquals(NATIVE_GROUP, menu.findItem(0).groupId)

                val metadata = mock(MediaItemTag::class.java)
                `when`(metadata.maybeAudioTrack).thenReturn(
                    Optional.of(MediaItemTag.AudioTrack.of(streams, if (streams.isEmpty()) -1 else 0))
                )
                `when`(fixture.player.currentMetadata).thenReturn(metadata)
                `when`(fixture.player.selectedAudioStream).thenReturn(Optional.ofNullable(streams.firstOrNull()))
                fixture.anchor.visibility = View.GONE
                PlayerAudioTrackMenu.bind(menu, NATIVE_GROUP, fixture.anchor, fixture.player, true, {})
                assertEquals(View.VISIBLE, fixture.anchor.visibility)
                assertEquals(streams.size + 1, menu.size())
                assertNotNull(menu.findItem(R.id.voice_over_translation))
                assertEquals(
                    if (streams.isEmpty()) fixture.context.getString(R.string.voice_over_audio_menu_title) else "Original",
                    fixture.anchor.text.toString()
                )

                fixture.eligibleTarget = null
                PlayerAudioTrackMenu.bind(menu, NATIVE_GROUP, fixture.anchor, fixture.player, true, {})
                assertEquals(View.GONE, fixture.anchor.visibility)
                assertEquals(0, menu.size())
            }
            fixture.assertNoRequest()
            assertNull(ShadowDialog.getLatestDialog())
        }
    }

    @Test
    fun voiceActionsPreserveNativeIndexesAndDispatchOnlyTheirOwnCallbacks() {
        VoiceOverUiFixture().use { fixture ->
            fixture.states.value = VoiceOverState(VoiceOverPhase.QUEUED, fixture.request)
            val menu = fixture.menu()
            var nativeSelections = 0
            menu.add(NATIVE_GROUP, 0, Menu.NONE, "Original").setOnMenuItemClickListener {
                nativeSelections++
                true
            }
            VoiceOverMenu.add(menu, fixture.anchor, fixture.player)
            VoiceOverMenu.add(menu, fixture.anchor, fixture.player)
            assertEquals(3, menu.size())
            assertTrue(R.id.voice_over_translation != 0 && R.id.voice_over_stop != 0)
            assertTrue(R.id.voice_over_translation != R.id.voice_over_stop)
            assertEquals(fixture.context.getString(R.string.voice_over_waiting), menu.findItem(R.id.voice_over_translation).title)
            assertTrue(menu.performIdentifierAction(0, 0))
            assertEquals(1, nativeSelections)
            verify(fixture.voiceOver, never()).stop()
            assertTrue(menu.performIdentifierAction(R.id.voice_over_stop, 0))
            verify(fixture.voiceOver).stop()
            assertEquals(1, nativeSelections)
            fixture.assertNoRequest()
        }
    }

    @Test
    fun clearingEligibilityRemovesOnlyVoiceItemsAndAnExistingSessionRemainsAccessible() {
        VoiceOverUiFixture().use { fixture ->
            val menu = fixture.menu()
            menu.add(NATIVE_GROUP, 0, Menu.NONE, "Original")
            VoiceOverMenu.add(menu, fixture.anchor, fixture.player)
            fixture.eligibleTarget = null
            VoiceOverMenu.add(menu, fixture.anchor, fixture.player)
            assertEquals(1, menu.size())
            assertNotNull(menu.findItem(0))
            fixture.states.value = VoiceOverState(VoiceOverPhase.NEEDS_LOGIN, fixture.request)
            VoiceOverMenu.add(menu, fixture.anchor, fixture.player)
            assertTrue(VoiceOverMenu.available(fixture.player))
            assertEquals(2, menu.size())
            assertEquals(fixture.context.getString(R.string.voice_over_unavailable), menu.findItem(R.id.voice_over_translation).title)
            fixture.assertNoRequest()
        }
    }

    @Test
    fun openingTheVoiceActionOnlyShowsConsent() {
        VoiceOverUiFixture().use { fixture ->
            val menu = fixture.menu()
            VoiceOverMenu.add(menu, fixture.anchor, fixture.player)
            assertTrue(menu.performIdentifierAction(R.id.voice_over_translation, 0))
            fixture.idle()
            assertTrue(ShadowDialog.getLatestDialog().isShowing)
            fixture.assertNoRequest()
        }
    }

    companion object {
        private const val NATIVE_GROUP = 714
    }
}

/** A service-context anchor attached to a real window, shared by the menu and dialog tests. */
internal class VoiceOverUiFixture : AutoCloseable {
    val activity = Robolectric.buildActivity(Activity::class.java)
    val context: Context
    val anchor: Button
    val voiceOver = mock(VoiceOverController::class.java)
    val player = mock(Player::class.java)
    val states = MutableStateFlow(VoiceOverState())
    val target = VoiceOverTarget(VoiceOverVideo("abcdefghijk", 310, "auto"), "profile", mock(PlayQueueItem::class.java))
    val request = VoiceOverRequest(target.video.id, target.video.durationSeconds, "auto", "en")
    var eligibleTarget: VoiceOverTarget? = target
    var playbackActive = false

    init {
        activity.get().setTheme(R.style.LightTheme)
        activity.setup().visible()
        context = ContextThemeWrapper(activity.get().applicationContext, R.style.LightTheme)
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear()
            .putString(context.getString(R.string.content_language_key), "en").commit()
        anchor = Button(context)
        activity.get().setContentView(anchor)
        anchor.layout(0, 0, 120, 48)
        `when`(player.voiceOver).thenReturn(voiceOver)
        `when`(player.hasVoiceOverSession).thenAnswer { states.value.hasSession }
        `when`(player.isVoiceOverPlaybackActive).thenAnswer { playbackActive }
        `when`(player.currentVoiceOverTarget).thenAnswer { eligibleTarget }
        `when`(voiceOver.state).thenReturn(states)
        `when`(voiceOver.hasSession).thenAnswer { states.value.hasSession }
        `when`(voiceOver.isPlaybackActive).thenAnswer { playbackActive }
        `when`(voiceOver.currentTarget()).thenAnswer { eligibleTarget }
        doAnswer {
            playbackActive = false
            states.value = VoiceOverState()
            null
        }.`when`(voiceOver).stop()
    }

    fun menu(): Menu = PopupMenu(context, anchor).menu

    fun idle() = shadowOf(Looper.getMainLooper()).idle()

    fun assertNoRequest() {
        verify(voiceOver, never()).start(any(VoiceOverTarget::class.java) ?: target, anyString(), anyString())
    }

    override fun close() {
        ShadowDialog.getLatestDialog()?.dismiss()
        idle()
        activity.pause().stop().destroy()
        idle()
    }
}
