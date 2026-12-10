/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.video

import android.app.Activity
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.WindowManager
import androidx.annotation.MainThread
import kotlin.math.sqrt
import org.schabi.newpipe.local.history.IncognitoMode

/**
 * Copies only the actual video surface. Never falls back to a window screenshot or a decoder
 * readback when the platform refuses the copy. The caller owns successful result bitmaps.
 */
class VideoFrameCapture {
    private val handler = Handler(Looper.getMainLooper())
    private var pending = false
    private var generation = 0L

    @MainThread
    fun capture(surface: SurfaceView, activity: Activity, isCurrent: () -> Boolean, result: (Bitmap?) -> Unit) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            result(null)
            return
        }
        val context = surface.context
        val ticket = IncognitoMode.capturePublicSession(context)
        val size = dimensions(surface.width, surface.height)
        if (pending || ticket < 0 || size == null || !canRead(surface, activity) || !isCurrent()) {
            result(null)
            return
        }
        val bitmap = try {
            Bitmap.createBitmap(size.first, size.second, Bitmap.Config.ARGB_8888)
        } catch (_: IllegalArgumentException) {
            result(null)
            return
        } catch (_: OutOfMemoryError) {
            result(null)
            return
        }
        val owner = generation
        pending = true
        try {
            PixelCopy.request(surface, bitmap, { status ->
                pending = false
                val valid = status == PixelCopy.SUCCESS &&
                    owner == generation && canRead(surface, activity) &&
                    IncognitoMode.isPublicSessionCurrent(context, ticket) && isCurrent()
                if (valid) {
                    result(bitmap)
                } else {
                    bitmap.recycle()
                    result(null)
                }
            }, handler)
        } catch (_: IllegalArgumentException) {
            pending = false
            bitmap.recycle()
            result(null)
        } catch (_: SecurityException) {
            pending = false
            bitmap.recycle()
            result(null)
        }
    }

    /** In-flight copies still own their destination until PixelCopy has returned. */
    @MainThread
    fun retire() {
        generation++
    }

    companion object {
        internal const val MAX_PIXELS = 8_294_400L
        private const val MAX_EDGE = 4096

        internal fun dimensions(width: Int, height: Int): Pair<Int, Int>? {
            if (width <= 0 || height <= 0) return null
            val pixels = width.toLong() * height
            val scale = minOf(
                1.0,
                MAX_EDGE.toDouble() / maxOf(width, height),
                sqrt(MAX_PIXELS.toDouble() / pixels)
            )
            return (width * scale).toInt().coerceAtLeast(1) to
                (height * scale).toInt().coerceAtLeast(1)
        }

        internal fun canRead(surface: SurfaceView, activity: Activity): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
            if (!surface.isAttachedToWindow || !surface.isShown || !surface.holder.surface.isValid) return false
            if (activity.isFinishing || activity.isDestroyed || activity.isInPictureInPictureMode) return false
            if (surface.windowToken != activity.window.decorView.windowToken) return false
            val flags = (surface.rootView.layoutParams as? WindowManager.LayoutParams)?.flags ?: 0
            return flags and WindowManager.LayoutParams.FLAG_SECURE == 0 &&
                activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE == 0
        }
    }
}
