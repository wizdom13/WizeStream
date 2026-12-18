/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.ui

import android.content.Context
import android.graphics.drawable.Drawable
import androidx.annotation.DrawableRes
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.DrawableCompat
import com.google.android.material.color.MaterialColors
import org.schabi.newpipe.R

/** Stable presentation shared by the visibility chooser and portrait order editor. */
internal object PlayerActionIcons {
    private val icons = mapOf(
        "audio_track" to R.drawable.ic_player_audio_track,
        "quality" to R.drawable.ic_smart_display,
        "speed" to R.drawable.ic_play_arrow,
        "queue" to R.drawable.ic_play_queue,
        "comments" to R.drawable.ic_comment,
        "notes" to R.drawable.ic_video_note,
        "segments" to R.drawable.ic_list,
        "resize" to R.drawable.ic_aspect_ratio,
        "projection" to R.drawable.ic_public,
        "danmaku" to R.drawable.ic_danmaku_enabled,
        "captions" to R.drawable.ic_closed_caption,
        "ab_repeat" to R.drawable.ic_repeat,
        "kodi" to R.drawable.ic_remote_control,
        "cast" to R.drawable.ic_devices,
        "cast_tv" to R.drawable.ic_cast,
        "browser" to R.drawable.ic_language,
        "share" to R.drawable.ic_share,
        "info" to R.drawable.ic_info_outline,
        "seek_back" to R.drawable.ic_seek_back,
        "seek_forward" to R.drawable.ic_seek_forward,
        "previous_playback" to R.drawable.ic_settings_backup_restore,
        "replay_peak" to R.drawable.ic_replay_peak,
        "sleep" to R.drawable.ic_sleep_timer,
        "sponsor" to R.drawable.ic_campaign,
        "equalizer" to R.drawable.ic_equalizer,
        "boost" to R.drawable.ic_volume_boost,
        "adjust" to R.drawable.ic_video_adjustments,
        "lock" to R.drawable.ic_touch_lock,
        "listen" to R.drawable.ic_waveform,
        "previous_chapter" to R.drawable.ic_previous,
        "next_chapter" to R.drawable.ic_next,
        "reverse_landscape" to R.drawable.ic_reverse_landscape,
        "mute" to R.drawable.ic_volume_off,
        "fullscreen" to R.drawable.ic_fullscreen
    )

    @DrawableRes
    fun drawableId(key: String): Int = icons[key] ?: R.drawable.ic_help

    fun drawable(context: Context, key: String): Drawable? = AppCompatResources.getDrawable(context, drawableId(key))?.mutate()?.also {
        DrawableCompat.setTint(it, MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, "Player action icon"))
    }
}
