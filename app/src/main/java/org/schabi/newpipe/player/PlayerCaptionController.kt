/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import android.content.Context
import android.content.SharedPreferences
import androidx.media3.common.C
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import java.lang.ref.WeakReference
import org.schabi.newpipe.R
import org.schabi.newpipe.player.helper.ChannelPlaybackProfileManager
import org.schabi.newpipe.player.helper.PlayerHelper
import org.schabi.newpipe.player.playqueue.PlayQueue

/** Owns caption renderer selection and persisted language preferences. */
internal class PlayerCaptionController(
    private val player: Player,
    private val context: Context,
    private val prefs: SharedPreferences,
    private val trackSelectorProvider: () -> DefaultTrackSelector?
) {
    private var temporaryCaptionQueue: WeakReference<PlayQueue>? = null
    private var temporaryLanguage: String? = null

    fun rendererIndex(): Int {
        if (player.exoPlayerIsNull()) return Player.RENDERER_UNAVAILABLE
        return (0 until player.exoPlayer.rendererCount).firstOrNull { index ->
            player.exoPlayer.getRendererType(index) == C.TRACK_TYPE_TEXT
        } ?: Player.RENDERER_UNAVAILABLE
    }

    fun preference(): String? {
        val temporaryQueue = temporaryCaptionQueue?.get()
        if (player.isPlaybackHistoryPrivate() && temporaryQueue != null && temporaryQueue === player.playQueue) {
            return temporaryLanguage
        }
        temporaryCaptionQueue = null
        temporaryLanguage = null
        val currentInfo = player.currentStreamInfo.orElse(null)
        val hasChannelOverride = currentInfo != null &&
            ChannelPlaybackProfileManager.hasCaptionPreference(context, currentInfo)
        return CaptionPreferenceStore.resolve(
            context,
            prefs,
            hasChannelOverride,
            if (hasChannelOverride) {
                ChannelPlaybackProfileManager.getCaptionPreference(context, currentInfo!!)
            } else {
                null
            }
        )
    }

    fun setPreference(language: String?) {
        val textRendererIndex = rendererIndex()
        val trackSelector = trackSelectorProvider()
        if (textRendererIndex != Player.RENDERER_UNAVAILABLE && trackSelector != null) {
            val parameters = trackSelector.buildUponParameters()
            if (language == null) {
                parameters.setRendererDisabled(textRendererIndex, true)
            } else {
                parameters
                    .setPreferredTextLanguages(
                        language,
                        PlayerHelper.captionLanguageStemOf(language)
                    )
                    .setPreferredTextRoleFlags(C.ROLE_FLAG_CAPTION)
                    .setRendererDisabled(textRendererIndex, false)
            }
            trackSelector.setParameters(parameters)
        }

        if (player.isPlaybackHistoryPrivate()) {
            temporaryCaptionQueue = player.playQueue?.let { WeakReference(it) }
            temporaryLanguage = language
            return
        }
        temporaryCaptionQueue = null
        temporaryLanguage = null

        // An explicit caption selection is also the fallback for future channels.
        // Existing channel-specific overrides still take precedence when they exist.
        CaptionPreferenceStore.saveGlobalFallback(context, prefs, language)
        val currentInfo = player.currentStreamInfo.orElse(null)
        ChannelPlaybackProfileManager.saveCaptionPreference(
            context,
            currentInfo,
            player.currentItem,
            language
        )
    }
}
