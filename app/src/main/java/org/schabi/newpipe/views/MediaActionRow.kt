// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.views

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.descendants
import org.schabi.newpipe.R

/** Size the artwork independently of the clickable area and the user's text scale. */
class MediaActionRow(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    override fun onFinishInflate() {
        super.onFinishInflate()
        descendants.filterIsInstance<TextView>().forEach(::sizeIcon)
    }

    companion object {
        @JvmStatic
        fun sizeIcon(label: TextView) {
            val size = label.resources.getDimensionPixelSize(R.dimen.media_action_icon)
            val (start, top, end, bottom) = label.compoundDrawablesRelative
            start?.setBounds(0, 0, size, size)
            top?.setBounds(0, 0, size, size)
            label.setCompoundDrawablesRelative(start, top, end, bottom)
        }
    }
}
