/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.learning

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.widget.ListView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.divider.MaterialDividerItemDecoration

/** Resolve divider color and thickness from the current theme, including dialog overlays. */
internal object NoteDividers {
    private fun divider(context: Context) = MaterialDividerItemDecoration(context, RecyclerView.VERTICAL).apply {
        isLastItemDecorated = false
    }

    @JvmStatic
    fun install(notes: RecyclerView) {
        notes.addItemDecoration(divider(notes.context))
    }

    fun install(notes: ListView) {
        val style = divider(notes.context)
        notes.divider = ColorDrawable(style.dividerColor)
        notes.dividerHeight = style.dividerThickness
    }
}
