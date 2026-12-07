/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import kotlin.math.roundToInt
import org.schabi.newpipe.R

/**
 * The close and more-actions buttons are siblings outside this bounded content area.
 * Measure the scrollable actions at their natural width, leaving room for the title when
 * displayed. Overflow stays reachable without hiding actions or changing their listeners.
 */
class AdaptivePrimaryActionsLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val actions = findViewById<HorizontalScrollView>(R.id.primaryActionsScroll)
        val metadata = findViewById<View>(R.id.metadataView)
        if (actions != null && metadata != null) {
            val params = actions.layoutParams as LayoutParams
            if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                params.width = LayoutParams.WRAP_CONTENT
            } else {
                val available = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
                val titleParams = metadata.layoutParams as LayoutParams
                val margins = if (metadata.visibility == View.GONE) 0 else titleParams.leftMargin + titleParams.rightMargin
                val reserved = if (metadata.visibility == View.GONE) {
                    0
                } else {
                    (dp(112) + margins).coerceAtMost((available - dp(48)).coerceAtLeast(margins)).coerceAtMost(available)
                }
                val budget = (available - reserved).coerceAtLeast(0)
                actions.measure(MeasureSpec.makeMeasureSpec(budget, MeasureSpec.AT_MOST), heightMeasureSpec)
                params.width = actions.measuredWidth
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}
