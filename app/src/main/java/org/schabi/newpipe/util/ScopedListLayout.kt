/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.content.Context
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.fragments.list.playlist.PlaylistFragment
import org.schabi.newpipe.info_list.ItemViewMode
import org.schabi.newpipe.local.playlist.LocalPlaylistFragment
import org.schabi.newpipe.recommendations.RecommendationsFragment

internal object ScopedListLayout {
    private fun key(fragment: Fragment): String? = when (fragment) {
        is PlaylistFragment, is LocalPlaylistFragment -> "playlist_list_layout"
        is RecommendationsFragment -> "for_you_list_layout"
        else -> null
    }

    @JvmStatic
    fun affects(fragment: Fragment, changedKey: String?): Boolean = changedKey != null && changedKey == key(fragment)

    @JvmStatic
    fun mode(fragment: Fragment): ItemViewMode = resolve(fragment.requireContext(), key(fragment))

    internal fun resolve(context: Context, key: String?): ItemViewMode {
        val mode = key?.let { PreferenceManager.getDefaultSharedPreferences(context).getString(it, null) }
        return if (mode == null || mode == context.getString(R.string.orientation_default_key)) {
            ThemeHelper.getItemViewMode(context)
        } else {
            ThemeHelper.resolveItemViewMode(context, mode)
        }
    }
}
