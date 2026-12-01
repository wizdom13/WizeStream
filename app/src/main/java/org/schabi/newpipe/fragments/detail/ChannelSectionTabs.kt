/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import android.view.View
import androidx.fragment.app.Fragment
import org.schabi.newpipe.R

internal object ChannelSectionTabs {
    @JvmStatic
    fun needsRebuild(adapter: TabAdapter, comments: Boolean, related: Boolean, sidebar: Boolean): Boolean = (adapter.getItemPositionByTitle(VideoDetailNavigationMapper.COMMENTS_TAB_TAG) >= 0) != comments ||
        (adapter.getItemPositionByTitle(VideoDetailNavigationMapper.RELATED_TAB_TAG) >= 0) != (related && !sidebar)

    @JvmStatic
    fun hideRelatedSidebar(fragment: Fragment, container: View?) {
        if (container == null) return
        container.visibility = View.GONE
        val manager = fragment.childFragmentManager
        manager.findFragmentById(R.id.relatedItemsLayout)?.let {
            manager.beginTransaction().remove(it).commitAllowingStateLoss()
        }
    }
}
