// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.views

import android.content.Context
import android.util.AttributeSet
import com.google.android.material.imageview.ShapeableImageView
import org.schabi.newpipe.R

/** Keep the usual diameter where possible, including when a fixed grid uses very narrow cells. */
class GridChannelAvatar(context: Context, attrs: AttributeSet) : ShapeableImageView(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val diameter = resources.getDimensionPixelSize(R.dimen.channel_item_grid_thumbnail_image_size)
        val side = minOf(resolveSize(diameter, widthMeasureSpec), resolveSize(diameter, heightMeasureSpec))
        val exact = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY)
        super.onMeasure(exact, exact)
    }
}
