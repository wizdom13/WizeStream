/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import java.time.OffsetDateTime
import org.schabi.newpipe.database.stream.StreamWithState
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.util.ContentBlockingHelper
import org.schabi.newpipe.util.StreamFilterSelection
import org.schabi.newpipe.util.StreamListFilter

/** Date, membership and blocking rules apply even when explicit chips override visibility defaults. */
internal class FeedItemFilter(
    private val selection: StreamFilterSelection,
    private val visibleCategories: Set<StreamListFilter>,
    private val showWatched: Boolean,
    private val showPartiallyWatched: Boolean,
    private val hideMembersOnly: Boolean,
    private val thresholdTime: OffsetDateTime?
) {
    fun matches(item: StreamWithState, blockingRules: ContentBlockingHelper.Rules): Boolean {
        if (hideMembersOnly && item.stream.requiresMembership) return false
        val stream = item.stream.toStreamInfoItem()
        if (thresholdTime != null && stream.uploadDate?.offsetDateTime()?.isBefore(thresholdTime) == true) return false
        if (blockingRules.isBlocked(stream)) return false
        val state = item.stateProgressMillis?.let { StreamStateEntity(item.stream.uid, it) }
        return selection.matchesVisible(stream, state, visibleCategories, showWatched, showPartiallyWatched, item.stream.contentCategory)
    }
}
