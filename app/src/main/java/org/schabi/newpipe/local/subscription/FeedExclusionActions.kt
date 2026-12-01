/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.content.Context
import org.schabi.newpipe.local.feed.FeedAllExclusions
import org.schabi.newpipe.profiles.ProfileManager

/** Captures the opening profile so an old dialog or undo cannot edit a newly selected profile. */
internal class FeedExclusionActions(context: Context, private val profileId: String) {
    private val application = context.applicationContext

    fun canEdit(): Boolean = ProfileManager.getActiveProfileId(application) == profileId && ProfileManager.getProfile(application, profileId) != null

    fun reinclude(keys: Set<String>): Set<String> = if (canEdit()) FeedAllExclusions.reinclude(application, profileId, keys) else emptySet()

    fun undo(removed: Set<String>) {
        if (canEdit()) FeedAllExclusions.undoReinclude(application, profileId, removed)
    }
}
