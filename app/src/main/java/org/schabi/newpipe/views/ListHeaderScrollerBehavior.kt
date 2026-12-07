/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.views

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.coordinatorlayout.widget.CoordinatorLayout

/** A fast-scroll overlay spans the visible viewport, not the off-screen scrolling content. */
class ListHeaderScrollerBehavior(context: Context, attrs: AttributeSet?) :
    CoordinatorLayout.Behavior<View>(context, attrs) {
    override fun layoutDependsOn(parent: CoordinatorLayout, child: View, dependency: View): Boolean = dependency is CollapsibleListHeader

    override fun onLayoutChild(parent: CoordinatorLayout, child: View, layoutDirection: Int): Boolean {
        parent.onLayoutChild(child, layoutDirection)
        parent.getDependencies(child).filterIsInstance<CollapsibleListHeader>().firstOrNull()?.let {
            layoutViewport(parent, child, it)
        }
        return true
    }

    override fun onDependentViewChanged(parent: CoordinatorLayout, child: View, dependency: View): Boolean {
        if (dependency is CollapsibleListHeader) layoutViewport(parent, child, dependency)
        return false
    }

    private fun layoutViewport(parent: CoordinatorLayout, child: View, header: CollapsibleListHeader) {
        if (child.visibility == View.GONE) return
        val bottom = parent.height - parent.paddingBottom
        val top = header.bottom.coerceIn(parent.paddingTop, bottom.coerceAtLeast(parent.paddingTop))
        val height = (bottom - top).coerceAtLeast(0)
        if (child.measuredHeight != height) {
            child.measure(
                View.MeasureSpec.makeMeasureSpec(child.measuredWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
        }
        if (child.top != top || child.bottom != bottom) {
            child.layout(child.left, top, child.right, bottom)
        }
    }
}
