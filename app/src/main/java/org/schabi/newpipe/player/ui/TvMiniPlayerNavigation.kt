/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.view.FocusFinder
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import java.lang.ref.WeakReference
import org.schabi.newpipe.R

/** A way out of an endless stream list without taking over vertical scrolling. */
class TvMiniPlayerNavigation(private val content: ViewGroup, private val sheet: ViewGroup) {
    private var origin: WeakReference<View>? = null
    private var position = RecyclerView.NO_POSITION

    fun dispatch(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0 || !event.hasNoModifiers()) return false
        val up = event.keyCode == KeyEvent.KEYCODE_DPAD_UP
        val rtl = content.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val end = if (rtl) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        if (!up && event.keyCode != end) return false
        if (BottomSheetBehavior.from(sheet).state != BottomSheetBehavior.STATE_COLLAPSED) return false
        val overlay = sheet.findViewById<ViewGroup>(R.id.overlay_layout) ?: return false
        if (up) {
            if (!overlay.hasFocus()) return false
            val row = origin?.get() ?: return false
            val list = row.parent as? RecyclerView ?: return false
            origin = null
            return row.isShown && list.getChildAdapterPosition(row) == position && row.requestFocus()
        }

        val row = content.findFocus() ?: return false
        val list = row.parent as? RecyclerView ?: return false
        if (list.layoutManager?.canScrollHorizontally() != false || row.findViewById<View>(R.id.itemVideoTitleView) == null) return false
        val direction = if (rtl) View.FOCUS_LEFT else View.FOCUS_RIGHT
        if (FocusFinder.getInstance().findNextFocus(list, row, direction) != null) return false
        val index = list.getChildAdapterPosition(row)
        if (index == RecyclerView.NO_POSITION) return false
        val close = overlay.findViewById<View>(R.id.overlay_close_button) ?: return false
        if (!close.isShown || !close.isEnabled || !close.isClickable || !close.requestFocus()) return false
        origin = WeakReference(row)
        position = index
        return true
    }
}
