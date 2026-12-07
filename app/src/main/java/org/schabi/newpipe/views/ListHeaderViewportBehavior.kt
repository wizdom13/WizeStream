/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.views

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.coordinatorlayout.widget.CoordinatorLayout
import com.google.android.material.appbar.AppBarLayout

/**
 * Measure scrolling content to its current viewport, rather than the fully collapsed
 * AppBar's viewport. Keep RecyclerView's pending scroll anchors in the normal layout
 * pass instead of measuring and laying it out again inside a dependent-view callback.
 */
class ListHeaderViewportBehavior(context: Context, attrs: AttributeSet?) :
    AppBarLayout.ScrollingViewBehavior(context, attrs) {

    private var collapsedHeight: Int? = null

    override fun onMeasureChild(
        parent: CoordinatorLayout,
        child: View,
        parentWidthMeasureSpec: Int,
        widthUsed: Int,
        parentHeightMeasureSpec: Int,
        heightUsed: Int
    ): Boolean {
        val handled = super.onMeasureChild(
            parent,
            child,
            parentWidthMeasureSpec,
            widthUsed,
            parentHeightMeasureSpec,
            heightUsed
        )
        val header = parent.getDependencies(child).filterIsInstance<CollapsibleListHeader>().firstOrNull()
        if (!handled || header == null) {
            collapsedHeight = null
            return handled
        }
        val fullHeight = child.measuredHeight
        collapsedHeight = fullHeight
        val available = viewportHeight(header, fullHeight)
        if (available != fullHeight) {
            child.measure(
                View.MeasureSpec.makeMeasureSpec(child.measuredWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.EXACTLY)
            )
        }
        return true
    }

    override fun onDependentViewChanged(
        parent: CoordinatorLayout,
        child: View,
        dependency: View
    ): Boolean {
        val changed = super.onDependentViewChanged(parent, child, dependency)
        val fullHeight = collapsedHeight
        if (dependency is CollapsibleListHeader && fullHeight != null &&
            child.visibility != View.GONE && child.measuredHeight != viewportHeight(dependency, fullHeight)
        ) {
            // Coalesce offset changes into the next normal measure/layout pass.
            child.requestLayout()
        }
        return changed
    }

    private fun viewportHeight(header: CollapsibleListHeader, fullHeight: Int): Int {
        val params = header.layoutParams as CoordinatorLayout.LayoutParams
        val offset = (params.behavior as? AppBarLayout.Behavior)?.topAndBottomOffset ?: 0
        val visibleRange = (header.totalScrollRange + offset).coerceIn(0, header.totalScrollRange)
        return (fullHeight - visibleRange).coerceAtLeast(0)
    }
}
