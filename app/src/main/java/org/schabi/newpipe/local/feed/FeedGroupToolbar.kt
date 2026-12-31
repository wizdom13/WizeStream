/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import org.schabi.newpipe.R

/** Prefer the selected group when the toolbar cannot fit both labels. */
class FeedGroupToolbar(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val title = getChildAt(0)
        val group = findViewById<TextView>(R.id.feed_group_toolbar_label)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val available = measuredWidth - paddingLeft - paddingRight - group.compoundPaddingLeft - group.compoundPaddingRight
        val height = measuredHeight - paddingTop - paddingBottom
        val needsSpace = group.isVisible && (
            group.paint.measureText(group.text.toString()) > available ||
                height < (title as TextView).lineHeight + group.lineHeight
            )
        val lines = if (needsSpace && height >= group.lineHeight * 2) 2 else 1
        if (title.isVisible == needsSpace || group.maxLines != lines) {
            title.isVisible = !needsSpace
            group.maxLines = lines
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
}
