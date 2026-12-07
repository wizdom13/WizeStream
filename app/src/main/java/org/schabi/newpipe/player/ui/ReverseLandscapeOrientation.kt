/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.ui

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.Surface
import androidx.appcompat.app.AppCompatActivity
import org.schabi.newpipe.util.DeviceUtils

/** Explicitly rotates an already-landscape player while leaving its fullscreen state unchanged. */
object ReverseLandscapeOrientation {
    @JvmStatic
    fun isAvailable(activity: AppCompatActivity): Boolean {
        return activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
            !DeviceUtils.isTv(activity) && !DeviceUtils.isDesktopMode(activity) &&
            !DeviceUtils.isInMultiWindow(activity)
    }

    @JvmStatic
    @Suppress("DEPRECATION")
    fun request(activity: AppCompatActivity): Boolean {
        if (!isAvailable(activity)) return false
        val target = oppositeLandscape(activity.windowManager.defaultDisplay.rotation) ?: return false
        activity.requestedOrientation = target
        return true
    }

    internal fun oppositeLandscape(rotation: Int): Int? = when (rotation) {
        Surface.ROTATION_0, Surface.ROTATION_90 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
        Surface.ROTATION_180, Surface.ROTATION_270 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        else -> null
    }

    @JvmStatic
    fun keepManualDirection(manual: Boolean, requested: Int, fallback: Int): Int {
        val landscapeLock = requested == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE ||
            requested == ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
        return if (manual && landscapeLock) requested else fallback
    }
}
