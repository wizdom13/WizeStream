/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import android.content.Context
import androidx.fragment.app.Fragment
import org.schabi.newpipe.R
import org.schabi.newpipe.local.tags.TagsHomeFragment

/** Stable additive Home ID. Follows the active service; existing Home defaults are unchanged. */
class TagsTab : Tab() {
    override fun getTabId(): Int = ID
    override fun getTabName(context: Context): String = context.getString(R.string.tags_home_title)
    override fun getDefaultTabIconRes(context: Context): Int = R.drawable.ic_tag_discovery
    override fun getFragment(context: Context): Fragment = TagsHomeFragment()

    companion object {
        const val ID = 14
    }
}
