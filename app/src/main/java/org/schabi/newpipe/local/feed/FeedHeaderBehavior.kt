/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.appbar.AppBarLayout
import org.schabi.newpipe.R

/**
 * A pull at the top of the Feed belongs to the refresh indicator before the
 * collapsing header. SwipeRefreshLayout normally offers its nested parent the
 * downward distance first, so a tall collapsed header can swallow the pull.
 */
class FeedHeaderBehavior(context: Context, attrs: AttributeSet) : AppBarLayout.Behavior(context, attrs) {
    private var deferredDownwardPull = false

    override fun onStartNestedScroll(
        parent: CoordinatorLayout,
        child: AppBarLayout,
        directTargetChild: View,
        target: View,
        nestedScrollAxes: Int,
        type: Int
    ): Boolean {
        if (type == ViewCompat.TYPE_TOUCH) deferredDownwardPull = false
        return super.onStartNestedScroll(parent, child, directTargetChild, target, nestedScrollAxes, type)
    }

    override fun onNestedPreScroll(
        coordinatorLayout: CoordinatorLayout,
        child: AppBarLayout,
        target: View,
        dx: Int,
        dy: Int,
        consumed: IntArray,
        type: Int
    ) {
        if (prioritizePull(target, dy, type)) return
        super.onNestedPreScroll(coordinatorLayout, child, target, dx, dy, consumed, type)
    }

    override fun onNestedScroll(
        coordinatorLayout: CoordinatorLayout,
        child: AppBarLayout,
        target: View,
        dxConsumed: Int,
        dyConsumed: Int,
        dxUnconsumed: Int,
        dyUnconsumed: Int,
        type: Int,
        consumed: IntArray
    ) {
        if (prioritizePull(target, dyUnconsumed, type)) {
            deferredDownwardPull = true
            return
        }
        super.onNestedScroll(coordinatorLayout, child, target, dxConsumed, dyConsumed, dxUnconsumed, dyUnconsumed, type, consumed)
    }

    override fun onStopNestedScroll(coordinatorLayout: CoordinatorLayout, abl: AppBarLayout, target: View, type: Int) {
        super.onStopNestedScroll(coordinatorLayout, abl, target, type)
        if (type != ViewCompat.TYPE_TOUCH) return
        val reveal = deferredDownwardPull && prioritizePull(target, -1, type)
        deferredDownwardPull = false
        // A short pull that did not start refresh can still reveal the header.
        if (reveal && topAndBottomOffset < 0) abl.setExpanded(true, true)
    }

    companion object {
        internal fun prioritizePull(target: View, dy: Int, type: Int): Boolean = type == ViewCompat.TYPE_TOUCH && dy < 0 &&
            target is SwipeRefreshLayout && target.id == R.id.swipeRefreshLayout &&
            target.isEnabled && !target.isRefreshing && !target.canChildScrollUp()
    }
}
