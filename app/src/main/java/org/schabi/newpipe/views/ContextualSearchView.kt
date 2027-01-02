/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.views

import android.content.Context
import androidx.appcompat.widget.SearchView

/** AppCompat clears the field while removing or installing a toolbar action view.
 * Only edits and explicit menu collapses should change the list underneath the player.
 */
class ContextualSearchView(context: Context) : SearchView(context) {
    var isChangingActionView = false
        private set

    override fun onActionViewCollapsed() {
        isChangingActionView = true
        try {
            super.onActionViewCollapsed()
        } finally {
            isChangingActionView = false
        }
    }

    override fun onActionViewExpanded() {
        isChangingActionView = true
        try {
            super.onActionViewExpanded()
        } finally {
            isChangingActionView = false
        }
    }
}
