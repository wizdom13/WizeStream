/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout
import kotlin.math.roundToInt

/** Both rows share the gap that fits four touch targets in the narrower landscape pane. */
internal class QueueTransportRow(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private val target = (48 * resources.displayMetrics.density).roundToInt()
    private val spacing = (8 * resources.displayMetrics.density).roundToInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val gap = ((available - 4 * target) / 3).coerceIn(0, spacing)
        for (i in 1 until childCount) {
            (getChildAt(i).layoutParams as LayoutParams).leftMargin = gap
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
