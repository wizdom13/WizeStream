/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.channel

import android.graphics.Rect
import android.view.View
import android.view.ViewTreeObserver
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.AppBarLayout
import java.util.function.IntPredicate

/** Follow remote focus even when moving to the first row produces no scroll event. */
internal class TvChannelFocus(
    private val list: RecyclerView,
    private val filters: AppBarLayout,
    private val metadata: AppBarLayout,
    private val tabs: View
) : ViewTreeObserver.OnGlobalFocusChangeListener {
    private var active = false

    fun attach() {
        active = true
        list.viewTreeObserver.addOnGlobalFocusChangeListener(this)
        updateHeaders()
    }

    fun detach() {
        active = false
        list.viewTreeObserver.removeOnGlobalFocusChangeListener(this)
    }

    override fun onGlobalFocusChanged(oldFocus: View?, newFocus: View?) = updateHeaders()

    private fun updateHeaders() {
        if (list.hasFocus()) {
            filters.setExpanded(false, false)
            metadata.setExpanded(false, false)
        } else if (filters.hasFocus() || metadata.hasFocus() || tabs.hasFocus()) {
            filters.setExpanded(true, false)
            metadata.setExpanded(true, false)
        }
    }

    /** ActionMode changes the viewport and can focus the toolbar while the dialog closes. */
    fun restoreSelection(matches: IntPredicate) {
        list.post {
            if (!active || !list.isShown) return@post
            for (index in 0 until list.childCount) {
                val row = list.getChildAt(index)
                val position = list.getChildAdapterPosition(row)
                if (position != RecyclerView.NO_POSITION && matches.test(position)) {
                    if (row.requestFocus()) {
                        updateHeaders()
                        row.requestRectangleOnScreen(Rect(0, 0, row.width, row.height), true)
                    }
                    break
                }
            }
        }
    }
}
