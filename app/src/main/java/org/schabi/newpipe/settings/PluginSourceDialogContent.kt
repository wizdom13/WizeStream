/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.StringRes

/** A single bounded-height content panel leaves Material's native button bar outside scrolling. */
internal object PluginSourceDialogContent {
    fun urlInput(context: Context, @StringRes help: Int, field: View): ScrollView = scroll(context) {
        addView(text(context, context.getString(help)))
        addView(field, matchWidth())
    }

    fun confirmation(context: Context, warning: String, follow: View, source: String): ScrollView = scroll(context) {
        addView(text(context, warning))
        addView(follow, matchWidth())
        addView(text(context, source))
    }

    private fun scroll(context: Context, content: LinearLayout.() -> Unit): ScrollView {
        val padding = (24 * context.resources.displayMetrics.density).toInt()
        return ScrollView(context).apply {
            isFillViewport = false
            isFocusable = false
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(padding, 0, padding, padding / 2)
                    content()
                },
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
        }
    }

    private fun text(context: Context, value: String) = TextView(context).apply {
        text = value
        setTextIsSelectable(true)
        setPadding(0, 0, 0, (12 * resources.displayMetrics.density).toInt())
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )
}
