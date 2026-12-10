/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.playlist

import android.view.View

/** Hide only the ordinary toolbar while a playlist owns a contextual ActionMode. */
internal class PlaylistSelectionChrome(private val toolbar: View?) : AutoCloseable {
    private var ownsHiddenToolbar = false

    fun hide() {
        if (toolbar?.visibility == View.VISIBLE) {
            ownsHiddenToolbar = true
            toolbar.visibility = View.GONE
        }
    }

    override fun close() {
        if (ownsHiddenToolbar) {
            ownsHiddenToolbar = false
            if (toolbar?.visibility == View.GONE) toolbar.visibility = View.VISIBLE
        }
    }
}
