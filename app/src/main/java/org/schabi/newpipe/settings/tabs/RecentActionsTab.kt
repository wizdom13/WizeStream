/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import android.content.Context
import androidx.fragment.app.Fragment
import org.schabi.newpipe.R
import org.schabi.newpipe.local.actions.RecentActionsFragment

/** Stable additive Home ID. Follows the active profile; existing Home defaults are unchanged. */
class RecentActionsTab : Tab() {
    override fun getTabId(): Int = ID
    override fun getTabName(context: Context): String = context.getString(R.string.recent_actions_title)
    override fun getDefaultTabIconRes(context: Context): Int = R.drawable.ic_history
    override fun getFragment(context: Context): Fragment = RecentActionsFragment()

    companion object {
        const val ID = 15
    }
}
