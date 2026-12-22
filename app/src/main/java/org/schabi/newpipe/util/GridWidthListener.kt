/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.view.View
import androidx.recyclerview.widget.RecyclerView

/** Stop tracking a grid as soon as the list switches layout managers. */
internal object GridWidthListener {
    @JvmStatic
    fun attach(list: RecyclerView, manager: RecyclerView.LayoutManager, onResize: Runnable) {
        val listener = object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                view: View,
                left: Int,
                top: Int,
                right: Int,
                bottom: Int,
                oldLeft: Int,
                oldTop: Int,
                oldRight: Int,
                oldBottom: Int
            ) {
                if (list.layoutManager !== manager) {
                    list.removeOnLayoutChangeListener(this)
                } else if (right - left != oldRight - oldLeft) {
                    onResize.run()
                }
            }
        }
        list.addOnLayoutChangeListener(listener)
    }
}
