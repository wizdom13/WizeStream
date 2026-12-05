/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.channel

import android.view.View
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.color.MaterialColors
import java.util.function.BooleanSupplier

/** Refresh only the selected channel list, without rebuilding the channel's other tabs. */
object ChannelTabRefreshControls {
    @JvmStatic
    fun bind(
        refresh: SwipeRefreshLayout,
        list: View,
        ready: BooleanSupplier,
        headerCollapsed: BooleanSupplier,
        reload: Runnable
    ) {
        refresh.setColorSchemeColors(
            MaterialColors.getColor(refresh, com.google.android.material.R.attr.colorPrimary)
        )
        fun blocked() = blocksRefresh(ready.asBoolean, list.canScrollVertically(-1), headerCollapsed.asBoolean)
        refresh.setOnChildScrollUpCallback { _, _ -> blocked() }
        refresh.setOnRefreshListener {
            requestRefresh(refresh, blocked(), reload)
        }
    }

    @JvmStatic
    fun unbind(refresh: SwipeRefreshLayout) {
        refresh.isRefreshing = false
        refresh.setOnRefreshListener(null)
        refresh.setOnChildScrollUpCallback(null)
    }

    internal fun blocksRefresh(ready: Boolean, contentAbove: Boolean, headerCollapsed: Boolean): Boolean = !ready || contentAbove || headerCollapsed

    internal fun requestRefresh(refresh: SwipeRefreshLayout, blocked: Boolean, reload: Runnable) {
        if (blocked) {
            refresh.isRefreshing = false
        } else {
            reload.run()
        }
    }
}
