package org.schabi.newpipe.fragments.list.channel

import android.view.MenuItem
import android.view.ViewGroup
import androidx.appcompat.widget.SearchView

/** A menu rebuild is not a user request to open the keyboard. */
internal class ChannelSearchRestore(private val expanded: Boolean, private val query: String) {
    var isRestoring = false
        private set

    fun applyTo(item: MenuItem) {
        if (!expanded || item.isActionViewExpanded || isRestoring) return
        val field = item.actionView as? SearchView ?: return
        val focusPolicy = field.descendantFocusability
        isRestoring = true
        try {
            field.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            if (item.expandActionView()) {
                field.setQuery(query, false)
                // Cancel SearchView's pending IME show before allowing the next explicit tap.
                field.clearFocus()
            }
        } finally {
            field.descendantFocusability = focusPolicy
            isRestoring = false
        }
    }
}
