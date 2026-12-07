/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.views

import android.content.Context
import android.util.AttributeSet
import com.google.android.material.appbar.AppBarLayout

/** Keep all list controls together, revealing them again on reverse vertical scroll. */
class CollapsibleListHeader @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : AppBarLayout(context, attrs) {
    override fun onFinishInflate() {
        super.onFinishInflate()
        for (index in 0 until childCount) {
            val params = getChildAt(index).layoutParams as LayoutParams
            params.scrollFlags = LayoutParams.SCROLL_FLAG_SCROLL or LayoutParams.SCROLL_FLAG_ENTER_ALWAYS
        }
    }
}
