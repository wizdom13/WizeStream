/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import android.app.Application
import android.content.Context
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.preference.PreferenceManager
import java.util.Optional
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.playqueue.PlayQueue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CaptionPreferenceStoreTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = context.getSharedPreferences(
        "caption-fallback-test",
        Context.MODE_PRIVATE
    )

    @Test
    fun selectedLanguagePersistsAcrossChannelsWithoutOverrides() {
        preferences.edit().clear().commit()
        CaptionPreferenceStore.saveGlobalFallback(context, preferences, "en")
        assertEquals("en", CaptionPreferenceStore.resolve(context, preferences, false, null))
        assertEquals("fr", CaptionPreferenceStore.resolve(context, preferences, true, "fr"))
        assertNull(CaptionPreferenceStore.resolve(context, preferences, true, null))
        assertEquals("en", CaptionPreferenceStore.resolve(context, preferences, false, null))
    }

    @Test
    fun privateCaptionChoiceStaysTemporaryUntilANewPublicQueue() {
        val publicPrefs = PreferenceManager.getDefaultSharedPreferences(context)
        val key = context.getString(R.string.caption_user_set_key)
        val previous = publicPrefs.getString(key, null)
        val previousMode = IncognitoMode.isEnabled(context)
        val player = mock(Player::class.java)
        val privateQueue = mock(PlayQueue::class.java)
        val nextQueue = mock(PlayQueue::class.java)
        val privacy = PlaybackHistoryPrivacy(publicPrefs)
        `when`(player.exoPlayerIsNull()).thenReturn(true)
        `when`(player.currentStreamInfo).thenReturn(Optional.empty<StreamInfo>())
        `when`(player.playQueue).thenReturn(privateQueue)
        `when`(player.isPlaybackHistoryPrivate()).thenAnswer { privacy.isPrivate(player.playQueue) }
        val controller = PlayerCaptionController(player, context, publicPrefs) { null }
        try {
            CaptionPreferenceStore.saveGlobalFallback(context, publicPrefs, "en")
            IncognitoMode.setEnabled(context, true)
            privacy.bind(privateQueue)
            controller.setPreference("fr")
            assertEquals("fr", controller.preference())
            assertEquals("en", publicPrefs.getString(key, null))
            IncognitoMode.setEnabled(context, false)
            controller.setPreference(null)
            assertNull(controller.preference())
            assertEquals("en", publicPrefs.getString(key, null))
            `when`(player.playQueue).thenReturn(nextQueue)
            privacy.bind(nextQueue)
            assertEquals("en", controller.preference())
            controller.setPreference("de")
            assertEquals("de", publicPrefs.getString(key, null))
        } finally {
            privacy.close()
            IncognitoMode.setEnabled(context, previousMode)
            CaptionPreferenceStore.saveGlobalFallback(context, publicPrefs, previous)
        }
    }

    @Test
    fun privatePlaybackParameterChangesApplyWithoutUpdatingPreferences() {
        val player = mock(Player::class.java)
        val engine = mock(ExoPlayer::class.java)
        val queue = mock(PlayQueue::class.java)
        val publicPrefs = PreferenceManager.getDefaultSharedPreferences(context)
        val before = publicPrefs.all.toMap()
        `when`(player.context).thenReturn(context)
        `when`(player.prefs).thenReturn(publicPrefs)
        `when`(player.exoPlayer).thenReturn(engine)
        `when`(player.currentStreamInfo).thenReturn(Optional.empty<StreamInfo>())
        `when`(player.playQueue).thenReturn(queue)
        `when`(player.isPlaybackHistoryPrivate()).thenReturn(true)
        val controller = PlaybackParametersController(player)
        controller.setParameters(1.5f, 1.25f, true)
        verify(engine).playbackParameters = PlaybackParameters(1.5f, 1.25f)
        verify(engine).skipSilenceEnabled = true
        assertEquals(before, publicPrefs.all)
    }

    @Test
    fun disablingCaptionsClearsFallbackWithoutRemovingChannelOverride() {
        preferences.edit().clear().commit()
        CaptionPreferenceStore.saveGlobalFallback(context, preferences, "en")
        CaptionPreferenceStore.saveGlobalFallback(context, preferences, null)
        assertNull(CaptionPreferenceStore.resolve(context, preferences, false, null))
        assertEquals("fr", CaptionPreferenceStore.resolve(context, preferences, true, "fr"))
        assertEquals(
            false,
            preferences.contains(context.getString(R.string.caption_user_set_key))
        )
    }
}
