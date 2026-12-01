/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local

import android.content.Context
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.local.feed.FeedScope

/** Library filters may follow navigation or explicitly keep a provider/all-provider choice. */
object LibraryServiceScope {
    const val FOLLOW_SELECTED = -2
    const val ALL_SERVICES = FeedScope.ALL_SERVICES

    @JvmStatic
    fun resolve(context: Context, selection: Int): FeedScope = resolve(selection, FeedScope.from(context))

    @JvmStatic
    fun resolve(selection: Int, selectedScope: FeedScope): FeedScope = when (selection) {
        FOLLOW_SELECTED -> selectedScope
        ALL_SERVICES -> FeedScope(ALL_SERVICES, SubscriptionEntity.YOUTUBE_MODE_ALL)
        else -> FeedScope(selection, SubscriptionEntity.YOUTUBE_MODE_ALL)
    }
}
