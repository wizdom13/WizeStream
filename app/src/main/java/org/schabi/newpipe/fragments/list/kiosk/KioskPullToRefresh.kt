/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import android.view.View
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.color.MaterialColors
import java.util.function.BooleanSupplier
import org.schabi.newpipe.R

/** Keep manual first-page reloads distinct from pagination and automatic refresh. */
object KioskPullToRefresh {
    @JvmStatic
    fun bind(root: View, list: RecyclerView, eligible: BooleanSupplier, refresh: Runnable) {
        val swipe = root.findViewById<SwipeRefreshLayout>(R.id.kiosk_swipe_refresh)
        swipe.setColorSchemeColors(
            MaterialColors.getColor(swipe, com.google.android.material.R.attr.colorPrimary, 0)
        )
        swipe.setOnChildScrollUpCallback { _, _ ->
            !eligible.asBoolean || list.canScrollVertically(-1)
        }
        swipe.setOnRefreshListener { request(swipe, eligible, refresh) }
    }

    internal fun request(swipe: SwipeRefreshLayout, eligible: BooleanSupplier, refresh: Runnable) {
        if (eligible.asBoolean) {
            refresh.run()
        } else {
            swipe.isRefreshing = false
        }
    }

    @JvmStatic
    fun finish(root: View?) {
        root?.findViewById<SwipeRefreshLayout>(R.id.kiosk_swipe_refresh)?.isRefreshing = false
    }

    @JvmStatic
    fun unbind(root: View?) {
        val swipe = root?.findViewById<SwipeRefreshLayout>(R.id.kiosk_swipe_refresh) ?: return
        swipe.isRefreshing = false
        swipe.setOnRefreshListener(null)
        swipe.setOnChildScrollUpCallback(null)
    }
}
