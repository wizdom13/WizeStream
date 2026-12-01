/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import org.schabi.newpipe.util.StreamFilterSelection
import org.schabi.newpipe.util.StreamListFilter

/** Explicit chips override their row's defaults before SQL pagination, as they do on screen. */
internal data class FeedVisibilityQuery(val played: Boolean, val partial: Boolean, val upcoming: Boolean) {
    companion object {
        fun resolve(played: Boolean, partial: Boolean, upcoming: Boolean, selection: StreamFilterSelection) = FeedVisibilityQuery(
            played || selection.watchFilters.isNotEmpty(),
            partial || selection.watchFilters.isNotEmpty(),
            upcoming || StreamListFilter.UPCOMING in selection.contentFilters
        )
    }
}
