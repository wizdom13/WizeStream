/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.seekbarpreview

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import android.view.View
import android.widget.ImageView
import androidx.core.graphics.BitmapCompat
import java.util.function.IntSupplier
import kotlin.math.roundToInt
import org.schabi.newpipe.util.DeviceUtils

/** Transfers the requested crop to the view without recycling a bitmap still being displayed. */
object SeekbarPreviewPresenter {
    @JvmStatic
    fun show(context: Context, crop: Bitmap?, target: ImageView, baseWidth: IntSupplier) {
        if (crop == null || crop.isRecycled) {
            target.setImageDrawable(null)
            target.visibility = View.GONE
            return
        }
        var displayed: Bitmap? = null
        try {
            val minimum = DeviceUtils.dpToPx(10, context).coerceAtLeast(1)
            val maximum = (crop.width * 2.5f).roundToInt().coerceAtLeast(minimum)
            val width = (baseWidth.asInt / 4f).roundToInt().coerceIn(minimum, maximum)
            val height = (crop.height * width.toDouble() / crop.width).roundToInt().coerceAtLeast(1)
            val scaled = BitmapCompat.createScaledBitmap(crop, width, height, null, true)
            target.setImageBitmap(scaled)
            displayed = scaled
            target.visibility = View.VISIBLE
        } catch (error: Exception) {
            target.setImageDrawable(null)
            target.visibility = View.GONE
            Log.w(SeekbarPreviewThumbnailHelper.TAG, "Could not display seek preview", error)
        } finally {
            // Scaling may return the input itself when the requested dimensions already match.
            if (crop !== displayed && !crop.isRecycled) crop.recycle()
        }
    }
}
