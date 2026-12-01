/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.views

import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/** Native progress tint/levels still own each layer; flat ranges start after the waveform. */
internal class UnplayedSeekBarTrack(private val density: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var colors = ColorStateList.valueOf(Color.GRAY)
    var playedFraction: Float = 0f
        set(value) {
            val next = value.coerceIn(0f, 1f)
            if (field != next) {
                field = next
                invalidateSelf()
            }
        }

    override fun draw(canvas: Canvas) {
        val left = bounds.left + bounds.width() * playedFraction
        if (left >= bounds.right || bounds.height() <= 0) return
        paint.color = colors.getColorForState(state, colors.defaultColor)
        canvas.drawRoundRect(left, bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), 2 * density, 2 * density, paint)
    }

    override fun setTintList(tint: ColorStateList?) {
        colors = tint ?: ColorStateList.valueOf(Color.GRAY)
        invalidateSelf()
    }

    override fun isStateful() = colors.isStateful
    override fun onStateChange(state: IntArray): Boolean {
        invalidateSelf()
        return true
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Required by Drawable")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    // ProgressBar can clone tinted LayerDrawables, including on Android 6.
    override fun getConstantState(): ConstantState = TrackState(density, colors, playedFraction)

    private class TrackState(private val density: Float, private val colors: ColorStateList, private val playedFraction: Float) : ConstantState() {
        override fun newDrawable(): Drawable = create(density)
        override fun newDrawable(resources: Resources?): Drawable = create(resources?.displayMetrics?.density ?: density)
        override fun getChangingConfigurations() = colors.changingConfigurations
        private fun create(targetDensity: Float) = UnplayedSeekBarTrack(targetDensity).apply {
            setTintList(this@TrackState.colors)
            playedFraction = this@TrackState.playedFraction
        }
    }
}
