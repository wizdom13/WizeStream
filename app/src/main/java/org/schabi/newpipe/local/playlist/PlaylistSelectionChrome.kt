/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.playlist

import android.view.View

/** Own only the normal controls that this contextual selection actually hid. */
internal class PlaylistSelectionChrome {
    private val hidden = linkedSetOf<View>()

    fun hide(vararg views: View?) {
        views.filterNotNull().forEach { view ->
            if (view.visibility == View.VISIBLE && hidden.add(view)) {
                view.visibility = View.GONE
            }
        }
    }

    fun restore() {
        hidden.forEach { view ->
            // Do not replace an unrelated visibility change.
            if (view.visibility == View.GONE) view.visibility = View.VISIBLE
        }
        hidden.clear()
    }
}
