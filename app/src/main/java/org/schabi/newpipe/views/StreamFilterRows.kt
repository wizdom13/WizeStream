// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.views

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout
import androidx.core.view.children
import kotlin.math.roundToInt
import org.schabi.newpipe.R

/** Keep content and watch status independently scrollable, including restored selections. */
class StreamFilterRows(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    var compact = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Budget 176dp per group at normal font size. Large text gets more room.
        val minimum = (352 * resources.displayMetrics.density * resources.configuration.fontScale.coerceAtLeast(1f)).roundToInt()
        val pair = compact && MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY &&
            MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight >= minimum
        if (pair != (orientation == HORIZONTAL)) {
            orientation = if (pair) HORIZONTAL else VERTICAL
            // API 23 drops divider width when redistributing weights in RTL. Keep it out
            // of measurement, with equal margins around the two scrolling viewports.
            foreground = if (pair) context.getDrawable(R.drawable.stream_filter_divider) else null
            val gap = if (pair) (2 * resources.displayMetrics.density).roundToInt() else 0
            children.forEach {
                val params = it.layoutParams as LayoutParams
                params.setMargins(gap, 0, gap, 0)
                params.width = if (pair) 0 else LayoutParams.MATCH_PARENT
                params.weight = if (pair) 1f else 0f
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
